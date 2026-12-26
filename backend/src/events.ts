import { Server } from 'node:http';
import { WebSocket, WebSocketServer } from 'ws';
import { Access, Principal } from './auth';
import { routes, wireSignal } from './contract';
import { ApiError } from './errors';
import { Screen } from './screen';
import { Hint, Storage } from './storage';

type Participant = {
  actor:Principal; socket:WebSocket; token:string; proof:string; pong:boolean; pending:number;
  lastCheck:number; checking:boolean;
};

export class Events {
  private hub=new WebSocketServer({noServer:true,maxPayload:160*1024,perMessageDeflate:false});
  private clients=new Map<string,Set<Participant>>();
  private timer:NodeJS.Timeout;
  constructor(server:Server,private readonly db:Storage,private readonly access:Access,private readonly screen:Screen) {
    server.on('upgrade',(req,socket,head)=>{
      const deny=(status:number)=>socket.end('HTTP/1.1 '+status+' Rejected\r\nConnection: close\r\n\r\n');
      socket.on('error',()=>socket.destroy());
      if(req.url!=='/api/v1/events' || req.headers.origin) {deny(403);return;}
      req.socket.setTimeout(10_000,()=>socket.destroy());
      void access.authenticate(req.headers,'events',30).then(actor=>{
        if(socket.destroyed)return;
        if((this.clients.get(actor.uid)?.size??0)>=5){deny(429);return;}
        req.socket.setTimeout(0);
        this.hub.handleUpgrade(req,socket,head,ws=>this.open({
          actor,socket:ws,token:req.headers.authorization!.slice(7),proof:String(req.headers['x-firebase-appcheck']),
          pong:true,pending:0,lastCheck:Date.now(),checking:false
        }));
      }).catch(error=>deny(error instanceof ApiError?error.status:503));
    });
    db.onHint=({uid,event})=>{
      if(event.type==='screen' && event.sessionId) {
        void db.redis.del('follow:session:'+event.sessionId).catch(()=>{});
      }
      for(const peer of this.clients.get(uid)??[]) void this.deliver(peer,event);
    };
    this.timer=setInterval(()=>{
      for(const group of this.clients.values()) for(const peer of group) void this.tick(peer);
    },20_000);
  }

  private send(p:Participant,value:unknown) {
    if(p.socket.readyState!==WebSocket.OPEN)return;
    if(p.socket.bufferedAmount>1_048_576 || p.actor.expiresAtMs<=Date.now()){p.socket.terminate();return;}
    p.socket.send(JSON.stringify(value));
  }

  private async deliver(p:Participant,event:Hint) {
    try {
      if(event.type!=='signal'){this.send(p,event);return;}
      if(!event.sessionId || !event.seq)return;
      // Re-check membership and active consent before sending any SDP or ICE over the wire.
      const message=await this.screen.pushSignal(p.actor,event.sessionId,event.seq);
      if(message) this.send(p,{...event,message});
    } catch { p.socket.close(1011,'Resync'); }
  }

  private open(p:Participant) {
    const {uid}=p.actor;
    const group=this.clients.get(uid)??new Set<Participant>();
    this.clients.set(uid,group);
    group.add(p);
    p.socket.on('error',()=>p.socket.terminate());
    p.socket.on('close',()=>{group.delete(p);if(group.size===0)this.clients.delete(uid);});
    p.socket.on('pong',()=>{p.pong=true;});
    p.socket.on('message',(raw,binary)=>{
      if(binary || p.pending>=64){p.socket.close(1008);return;}
      void this.receive(p,raw.toString());
    });
    this.send(p,{type:'ready'});
    void this.presence(p).catch(()=>p.socket.close(1011));
  }

  private async presence(p:Participant) {
    if(p.actor.role==='child') {
      await this.db.redis.set('follow:presence:'+p.actor.uid,String(Date.now()),{EX:55});
    }
  }

  private async tick(p:Participant) {
    if(!p.pong || p.actor.expiresAtMs<=Date.now() || !this.db.redis.isReady){p.socket.terminate();return;}
    p.pong=false;
    try {
      p.socket.ping();
      if(Date.now()-p.lastCheck>=60_000 && !p.checking) {
        p.checking=true;
        const verified=await this.access.identity.verify(p.token,p.proof);
        if(verified.uid!==p.actor.uid || verified.role!==p.actor.role) throw new Error();
        p.lastCheck=Date.now();p.checking=false;
      }
      await this.presence(p);
    } catch { p.socket.close(1008); }
  }

  private async receive(p:Participant,raw:string) {
    p.pending++;
    let requestId:string|undefined;
    try {
      const event=wireSignal.parse(JSON.parse(raw));
      requestId=event.requestId;
      await this.access.consume(p.actor,requestId,String(event.requestTime),'signalScreen',routes.signalScreen.limit);
      await this.screen.signalScreen(p.actor,event.data);
      this.send(p,{type:'ack',requestId,ok:true});
    } catch {
      if(requestId)this.send(p,{type:'ack',requestId,ok:false});
      else p.socket.close(1008);
    } finally { p.pending--; }
  }

  close() {
    clearInterval(this.timer);
    for(const ws of this.hub.clients)ws.terminate();
    this.hub.close();
  }
}
