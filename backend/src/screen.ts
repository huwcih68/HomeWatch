import { createHmac, randomBytes } from 'node:crypto';
import { PoolClient } from 'pg';
import { Body, validateSignal } from './contract';
import { Identity, Principal } from './auth';
import { Settings } from './config';
import { linked, randomId } from './queries';
import { ApiError, allowed, fresh, tooMany } from './errors';
import { audit, Emit, Link, notifyLink, Storage } from './storage';

type Session={session_id:string;link_id:string;quality:number;status:'requested'|'active'|'ended';expires_at:Date};
const ok={ok:true} as const;
const columns='seq::double precision AS seq,message_id AS "messageId",sender_id AS "senderId",type,data';
const signalQuery='SELECT '+columns+' FROM signaling WHERE session_id=$1 AND sender_id<>$2 ';
const cacheKey=(sessionId:string)=>'follow:session:'+sessionId;

async function finish(tx:PoolClient,emit:Emit,link:Link,id:string,uid:string,reason:string) {
  await tx.query("UPDATE screen_sessions SET status='ended',ended_at=now(),reason=$2 WHERE session_id=$1",[id,reason]);
  await tx.query('DELETE FROM signaling WHERE session_id=$1',[id]);
  await audit(tx,uid,'screen.'+reason,link.device_id,id);
  notifyLink(emit,link,'screen',id);
  notifyLink(emit,link,'devices');
}

export class Screen {
  constructor(private readonly db:Storage,private readonly config:Settings,private readonly identity:Identity){}

  private async read(tx:PoolClient,actor:Principal,id:string,activeOnly=false) {
    // Redis can only suggest the device ID. Every operation checks the current SQL link and session.
    let deviceId=await this.db.redis.get(cacheKey(id));
    if(!deviceId) {
      const owner=(await tx.query('SELECT device_id FROM screen_sessions JOIN device_links USING(link_id) WHERE session_id=$1',[id])).rows[0];
      allowed(owner);
      deviceId=owner.device_id as string;
    }
    const link=await linked(tx,actor,deviceId);
    const s=(await tx.query<Session>('SELECT * FROM screen_sessions WHERE session_id=$1 AND link_id=$2 FOR UPDATE',[id,link.link_id])).rows[0];
    allowed(s);
    if(activeOnly) allowed(s.status==='active' && +s.expires_at>Date.now());
    if(s.status!=='ended' && +s.expires_at>Date.now()) {
      await this.db.redis.set(cacheKey(id),deviceId,{PX:Math.max(1,+s.expires_at-Date.now()),NX:true});
    }
    return {link,s};
  }

  async requestScreen(actor:Principal,b:Body<'requestScreen'>) {
    const sessionId=randomId();
    const fid=await this.db.transaction(async(tx,emit)=>{
      const link=await linked(tx,actor,b.deviceId);
      if(link.next_request_at && +link.next_request_at>Date.now()) tooMany();
      const previous=(await tx.query<Session>("SELECT * FROM screen_sessions WHERE link_id=$1 AND status<>'ended' FOR UPDATE",[link.link_id])).rows[0];
      if(previous) {
        if(+previous.expires_at>Date.now()) throw new ApiError(409,'already-exists','Thiết bị đã có phiên hoặc yêu cầu.');
        await finish(tx,emit,link,previous.session_id,'system','expired');
      }
      await tx.query("INSERT INTO screen_sessions(session_id,link_id,quality,status,expires_at) VALUES ($1,$2,$3,'requested',now()+interval '90 seconds')",
        [sessionId,link.link_id,b.quality]);
      await tx.query("UPDATE devices SET next_request_at=now()+interval '30 seconds' WHERE device_id=$1",[b.deviceId]);
      await audit(tx,actor.uid,'screen.request',b.deviceId,sessionId);
      notifyLink(emit,link,'devices');
      notifyLink(emit,link,'screen',sessionId);
      return link.fid;
    });
    const notified=fid?await this.identity.notify(fid,sessionId):false;
    return {sessionId,notified};
  }

  async getScreen(actor:Principal,b:Body<'getScreen'>) {
    return this.db.transaction(async(tx,emit)=>{
      const {s,link}=await this.read(tx,actor,b.sessionId);
      if(s.status!=='ended' && +s.expires_at<=Date.now()) {
        await finish(tx,emit,link,b.sessionId,'system','expired');
        s.status='ended';
      }
      return {sessionId:b.sessionId,quality:s.quality,deviceId:link.device_id,parentId:link.parent_id,
        status:s.status,expiresAtMs:+s.expires_at};
    });
  }

  async acceptScreen(actor:Principal,b:Body<'acceptScreen'>) {
    return this.db.transaction(async(tx,emit)=>{
      const {s,link}=await this.read(tx,actor,b.sessionId);
      fresh(s.status==='requested' && +s.expires_at>Date.now());
      const row=(await tx.query("UPDATE screen_sessions SET status='active',accepted_at=now(),expires_at=now()+interval '30 minutes' WHERE session_id=$1 RETURNING expires_at",
        [b.sessionId])).rows[0];
      await audit(tx,actor.uid,'screen.accept',link.device_id,b.sessionId);
      notifyLink(emit,link,'screen',b.sessionId);
      return {expiresAtMs:+row.expires_at};
    });
  }

  async endScreen(actor:Principal,b:Body<'endScreen'>) {
    return this.db.transaction(async(tx,emit)=>{
      const {s,link}=await this.read(tx,actor,b.sessionId);
      if(s.status!=='ended') await finish(tx,emit,link,b.sessionId,actor.uid,'end');
      return ok;
    });
  }

  async getIceServers(actor:Principal,b:Body<'getIceServers'>) {
    return this.db.transaction(async tx=>{
      const {s,link}=await this.read(tx,actor,b.sessionId,true);
      await audit(tx,actor.uid,'screen.ice',link.device_id,b.sessionId);
      const host=this.config.TURN_HOST;
      const listener=host+':'+this.config.TURN_PORT;
      const username=Math.floor(+s.expires_at/1000)+':'+randomBytes(16).toString('hex');
      const credential=createHmac('sha1',this.config.TURN_SECRET).update(username).digest('base64');
      return {iceServers:[
        {urls:['stun:'+listener],username:'',credential:''},
        {urls:['turn:'+listener+'?transport=udp','turn:'+listener+'?transport=tcp','turns:'+host+':5349?transport=tcp'],username,credential}
      ]};
    });
  }

  async signalScreen(actor:Principal,b:Body<'signalScreen'>) {
    validateSignal(b,actor.role==='child');
    return this.db.transaction(async(tx,emit)=>{
      const {link}=await this.read(tx,actor,b.sessionId,true);
      const result=await tx.query('INSERT INTO signaling(session_id,message_id,sender_id,type,data) VALUES ($1,$2,$3,$4,$5) '+
        'ON CONFLICT(session_id,message_id) DO NOTHING RETURNING seq',[b.sessionId,b.messageId,actor.uid,b.type,b.data]);
      if(!result.rowCount) {
        const prior=(await tx.query('SELECT sender_id,type,data FROM signaling WHERE session_id=$1 AND message_id=$2',[b.sessionId,b.messageId])).rows[0];
        fresh(prior?.sender_id===actor.uid && prior.type===b.type && prior.data===b.data);
        return ok;
      }
      emit(actor.role==='child'?link.parent_id:link.device_id,
        {type:'signal',sessionId:b.sessionId,deviceId:link.device_id,seq:Number(result.rows[0].seq)});
      return ok;
    });
  }

  async listSignals(actor:Principal,b:Body<'listSignals'>) {
    return this.db.transaction(async tx=>{
      await this.read(tx,actor,b.sessionId,true);
      const result=await tx.query(signalQuery+'AND seq>$3 ORDER BY seq LIMIT 500',[b.sessionId,actor.uid,b.afterSeq??0]);
      return {messages:result.rows};
    });
  }

  async pushSignal(actor:Principal,id:string,seq:number) {
    return this.db.transaction(async tx=>{
      await this.read(tx,actor,id,true);
      return (await tx.query(signalQuery+'AND seq=$3',[id,actor.uid,seq])).rows[0];
    });
  }

  async cleanup() {
    const expired=await this.db.pool.query("SELECT session_id,device_id FROM screen_sessions JOIN device_links USING(link_id) WHERE status<>'ended' AND expires_at<=now() LIMIT 200");
    for(const row of expired.rows) {
      const system:Principal={uid:row.device_id,role:'child',expiresAtMs:Date.now()+1000};
      try { await this.getScreen(system,{sessionId:row.session_id}); } catch(error) {
        if(!(error instanceof ApiError && error.status===403)) throw error;
      }
    }
    await this.db.pool.query("DELETE FROM pairing_requests WHERE expires_at<=now()");
    await this.db.pool.query("DELETE FROM screen_sessions WHERE ended_at<now()-interval '1 day'");
    await this.db.pool.query("DELETE FROM location_history WHERE captured_at<=now()-interval '7 days'");
    await this.db.pool.query('SELECT public.prune_expired_audit()');
  }
}
