import { createHash } from 'node:crypto';
import { Body } from './contract';
import { Principal } from './auth';
import { account, linked, lockUid, randomId } from './queries';
import { ApiError, allowed, fresh } from './errors';
import { audit, notifyLink, Storage } from './storage';

const hashCode = (code:string)=>createHash('sha256').update(code).digest('hex');
const ok = {ok:true} as const;
const coords = 'latitude,longitude,accuracy,(extract(epoch FROM captured_at)*1000)::double precision AS "capturedAtMs"';

export class Family {
  constructor(private readonly db: Storage) {}

  async listDevices(actor:Principal) {
    const result = await this.db.pool.query(
      'SELECT d.device_id AS "deviceId",l.link_id AS "linkId",d.name,d.last_seen,d.sharing,d.status,s.session_id AS "sessionId" '+
      'FROM devices d JOIN device_links l USING(device_id) LEFT JOIN screen_sessions s ON s.link_id=l.link_id AND s.status<>\'ended\' AND s.expires_at>now() '+
      'WHERE '+(actor.role==='child'?'l.device_id':'l.parent_id')+'=$1 ORDER BY d.name,d.device_id',[actor.uid]);
    const present = result.rows.length ? await this.db.redis.mGet(
      result.rows.map(row=>'follow:presence:'+row.deviceId)) : [];
    return {devices:result.rows.map(({last_seen,...row},i)=>({
      ...row,lastSeenMs:Math.max(last_seen.getTime(),Number(present[i]??0))
    }))};
  }

  async createPairing(actor:Principal) {
    const code=randomId(10,'ABCDEFGHJKLMNPQRSTUVWXYZ23456789');
    return this.db.transaction(async tx=>{
      await account(tx,actor);
      const row = (await tx.query(
        "INSERT INTO pairing_requests(code_hash,parent_id,expires_at) VALUES($1,$2,now()+interval '5 minutes') "+
        'ON CONFLICT(parent_id) DO UPDATE SET code_hash=EXCLUDED.code_hash,expires_at=EXCLUDED.expires_at RETURNING expires_at',
        [hashCode(code),actor.uid])).rows[0];
      return {code,expiresAtMs:row.expires_at.getTime()};
    });
  }

  async redeemPairing(actor:Principal,b:Body<'redeemPairing'>) {
    const deviceId=actor.uid;
    return this.db.transaction(async(tx,emit)=>{
      await lockUid(tx,deviceId);
      const pairing=(await tx.query('DELETE FROM pairing_requests WHERE code_hash=$1 AND expires_at>clock_timestamp() RETURNING parent_id',
        [hashCode(b.code)])).rows[0];
      if (!pairing) throw new ApiError(412,'failed-precondition','Mã ghép nối sai hoặc đã hết hạn.');
      allowed(pairing.parent_id!==deviceId);
      await account(tx,actor);
      const inserted=await tx.query('INSERT INTO devices(device_id,name) VALUES ($1,$2) ON CONFLICT DO NOTHING',[deviceId,b.name]);
      if (!inserted.rowCount) throw new ApiError(409,'already-exists','Thiết bị đã liên kết.');
      await tx.query('INSERT INTO device_links(link_id,device_id,parent_id) VALUES ($1,$2,$3)',[randomId(),deviceId,pairing.parent_id]);
      await audit(tx,deviceId,'pair',deviceId);
      for (const uid of [deviceId,pairing.parent_id]) emit(uid,{type:'devices',deviceId});
      return {deviceId};
    });
  }

  async registerInstallation(actor:Principal,b:Body<'registerInstallation'>) {
    return this.db.transaction(async tx=>{
      await linked(tx,actor,actor.uid);
      await tx.query('UPDATE devices SET fid=$1 WHERE device_id=$2',[b.fid,actor.uid]);
      return ok;
    });
  }

  async unlinkDevice(actor:Principal,b:Body<'unlinkDevice'>) {
    return this.db.transaction(async(tx,emit)=>{
      await lockUid(tx,b.deviceId);
      const link=await linked(tx,actor,b.deviceId);
      const active=(await tx.query("SELECT session_id FROM screen_sessions WHERE link_id=$1 AND status<>'ended'",[link.link_id])).rows[0];
      if(active) {
        await audit(tx,actor.uid,'screen.unlink',b.deviceId,active.session_id);
        notifyLink(emit,link,'screen',active.session_id);
      }
      // Cascade removes device, history, grants, sessions, FID and signaling inside one transaction.
      await tx.query("DELETE FROM users WHERE uid=$1 AND role='child'",[b.deviceId]);
      await audit(tx,actor.uid,'unlink',b.deviceId);
      notifyLink(emit,link,'devices');
      return ok;
    });
  }

  async heartbeat(actor:Principal,b:Body<'heartbeat'>) {
    return this.db.transaction(async(tx,emit)=>{
      const link=await linked(tx,actor,actor.uid);
      allowed(link.link_id===b.linkId);
      await tx.query('UPDATE devices SET sharing=$1,status=$2,last_seen=clock_timestamp() WHERE device_id=$3',
        [b.sharing,b.status,actor.uid]);
      if(link.sharing!==b.sharing) await audit(tx,actor.uid,b.sharing?'location.start':'location.stop',actor.uid);
      notifyLink(emit,link,'devices');
      return ok;
    });
  }

  async publishLocation(actor:Principal,b:Body<'publishLocation'>) {
    const now=Date.now();
    fresh(b.capturedAtMs>=now-600_000 && b.capturedAtMs<=now+30_000);
    return this.db.transaction(async(tx,emit)=>{
      const link=await linked(tx,actor,actor.uid);
      allowed(link.link_id===b.linkId && link.sharing);
      const last=(await tx.query('SELECT captured_at FROM location_history WHERE link_id=$1 ORDER BY captured_at DESC LIMIT 1',[b.linkId])).rows[0];
      fresh(b.capturedAtMs>=link.linked_at.getTime() && (!last || b.capturedAtMs>last.captured_at.getTime()));
      await tx.query('INSERT INTO location_history(link_id,captured_at,latitude,longitude,accuracy) VALUES ($1,$2,$3,$4,$5)',
        [b.linkId,new Date(b.capturedAtMs),b.latitude,b.longitude,b.accuracy]);
      await tx.query('UPDATE devices SET last_seen=clock_timestamp() WHERE device_id=$1',[actor.uid]);
      emit(link.parent_id,{type:'location',deviceId:actor.uid});
      emit(link.parent_id,{type:'devices',deviceId:actor.uid});
      return ok;
    });
  }

  async openLocation(actor:Principal,b:Body<'openLocation'>) {
    return this.db.transaction(async tx=>{
      const link=await linked(tx,actor,b.deviceId);
      const row=(await tx.query("UPDATE device_links SET grant_expires_at=now()+interval '5 minutes' WHERE link_id=$1 RETURNING grant_expires_at",
        [link.link_id])).rows[0];
      await audit(tx,actor.uid,'location.open',b.deviceId);
      return {linkId:link.link_id,expiresAtMs:row.grant_expires_at.getTime()};
    });
  }

  async getLocation(actor:Principal,b:Body<'getLocation'>) {
    return this.db.transaction(async tx=>{
      const link=await linked(tx,actor,b.deviceId);
      allowed(link.link_id===b.linkId && link.grant_expires_at && +link.grant_expires_at>Date.now());
      const result=await tx.query('SELECT '+coords+' FROM locations WHERE link_id=$1',[b.linkId]);
      await audit(tx,actor.uid,'location.read',b.deviceId);
      return {point:result.rows[0]??null};
    });
  }

  async locationHistory(actor:Principal,b:Body<'locationHistory'>) {
    fresh(b.toMs>b.fromMs && b.toMs-b.fromMs<=26*3600_000 && b.toMs<=8640000000000000);
    fresh(b.afterMs===undefined || (b.afterMs>=b.fromMs && b.afterMs<b.toMs));
    return this.db.transaction(async tx=>{
      const link=await linked(tx,actor,b.deviceId);
      allowed(link.link_id===b.linkId && link.grant_expires_at && +link.grant_expires_at>Date.now());
      const result=await tx.query('SELECT '+coords+' FROM location_history WHERE link_id=$1 AND captured_at>=$2 AND captured_at<$3 '+
        "AND captured_at>$4 AND captured_at>now()-interval '7 days' ORDER BY captured_at LIMIT 501",
        [b.linkId,new Date(b.fromMs),new Date(b.toMs),new Date(b.afterMs??b.fromMs-1)]);
      await audit(tx,actor.uid,'location.history',b.deviceId);
      return {points:result.rows.slice(0,500),nextAfterMs:result.rows.length>500?result.rows[499].capturedAtMs:null};
    });
  }
}
