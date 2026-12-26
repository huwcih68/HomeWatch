const {test,before,after}=require('node:test');
const assert=require('node:assert/strict');
const {randomUUID,randomBytes}=require('node:crypto');
const {once}=require('node:events');
const {Pool}=require('pg');
const WebSocket=require('ws');
const {createServer}=require('../dist/main');
const {migrate}=require('../dist/migrate');
const {unauthorized}=require('../dist/errors');

const config={
  DATABASE_URL:process.env.TEST_RUNTIME_DATABASE_URL||process.env.TEST_DATABASE_URL,REDIS_URL:process.env.TEST_REDIS_URL,
  FIREBASE_APP_ID:'test',FIREBASE_PROJECT_ID:'demo',TURN_HOST:'turn.example.test',
  TURN_SECRET:randomBytes(32).toString('hex'),TURN_PORT:3479,PORT:0,
};
const adminUrl=process.env.TEST_DATABASE_URL;
for(const url of [config.DATABASE_URL,adminUrl,config.REDIS_URL]) {
  if(!url || !['localhost','127.0.0.1','[::1]','postgres','db','redis'].includes(new URL(url).hostname))throw new Error('Use isolated local test services.');
}
if(!new URL(config.DATABASE_URL).pathname.endsWith('_test') ||
   new URL(config.DATABASE_URL).pathname!==new URL(adminUrl).pathname)throw new Error('Both database names must match and end in _test.');
const fixtures=new Pool({connectionString:adminUrl});
const prefix=randomBytes(6).toString('hex');
const uid=name=>prefix+'_'+name;
const pushes=[];
const identity={
  async verify(token,proof){
    if(proof!=='app' || !token.startsWith(prefix+'_') || token===uid('revoked'))unauthorized();
    return {uid:token,role:token.startsWith(uid('c'))?'child':'parent',expiresAtMs:Date.now()+600_000};
  },
  async notify(fid,sessionId){pushes.push({fid,sessionId});return true;},
  async close(){}
};
let api,url;
before(async()=>{
  await migrate(adminUrl);
  await migrate(adminUrl);
  api=await createServer(config,identity);
  await api.app.listen(0,'127.0.0.1');
  url=await api.app.getUrl();
});
after(async()=>{if(api)await api.close();await fixtures.end();});
function headers(user) {
  return {Authorization:'Bearer '+uid(user),'X-Firebase-AppCheck':'app','X-Request-Time':String(Date.now()),'X-Request-Id':randomUUID()};
}

async function call(user,action,data={},status=200,extra={}) {
  const response=await fetch(url+'/api/v1/'+action,{method:'POST',
    headers:{...headers(user),'Content-Type':'application/json',...extra},body:JSON.stringify(data)});
  const body=await response.json();
  assert.equal(response.status,status,action+' returned '+response.status+' '+(body.code??''));
  return body;
}
async function pair(p,c){
  const {code}=await call(p,'createPairing');
  await call(c,'redeemPairing',{name:'Android',code});
  return (await call(c,'listDevices')).devices[0];
}
async function connect(user) {
  const ws=new WebSocket(url.replace(/^http/,'ws')+'/api/v1/events',{headers:headers(user)});
  await once(ws,'open');
  return ws;
}
function wait(ws,type){
  return new Promise((resolve,reject)=>{
    const timer=setTimeout(()=>reject(new Error('Timed out: '+type)),8000);
    const handler=raw=>{const event=JSON.parse(raw.toString());if(event.type===type){
      clearTimeout(timer);ws.off('message',handler);resolve(event);
    }};
    ws.on('message',handler);
  });
}

test('HTTP, OpenAPI, authentication, replay nonce and quota',async()=>{
  assert.equal((await fetch(url+'/health')).status,200);
  assert.equal((await fetch(url+'/openapi.json')).status,200);
  assert.equal((await fetch(url+'/docs/')).status,200);
  await call('revoked','listDevices',{},401);
  await call('p','listDevices',{},401,{'X-Firebase-AppCheck':'invalid'});
  await call('p','listDevices',{},400,{'X-Request-Time':'1000000000000'});
  const h=headers('p');
  await call('p','listDevices',{},200,h);
  await call('p','listDevices',{},409,h);
  await call('c','createPairing',{},403);
  await call('p','listDevices',{parentId:uid('stranger')},400);
  for(let i=0;i<5;i++)await call('plimit','createPairing');
  await call('plimit','createPairing',{},429);
});

test('WebSocket rejects invalid App Check, reused handshake and foreign origin',async()=>{
  const endpoint=url.replace(/^http/,'ws')+'/api/v1/events';
  async function denied(h,code){
    const ws=new WebSocket(endpoint,{headers:h,handshakeTimeout:5000});
    await assert.rejects(once(ws,'open'),new RegExp('Unexpected server response: '+code));
  }
  const h=headers('sockets');
  await denied({...h,'X-Firebase-AppCheck':'invalid'},401);
  await denied({...h,Origin:'https://untrusted.invalid'},403);
  const ws=new WebSocket(endpoint,{headers:h});
  await once(ws,'open');
  try{await denied(h,409);}finally{ws.terminate();}
});

test('Database runtime role cannot modify schema, migration history or audit entries',
  {skip:!process.env.TEST_RUNTIME_DATABASE_URL},async()=>{
    const result=await api.db.pool.query("SELECT has_schema_privilege(current_user,'public','CREATE') AS ddl, "+
      "has_table_privilege(current_user,'schema_migrations','UPDATE') AS migrations, "+
      "has_table_privilege(current_user,'audit_logs','UPDATE') AS audit, "+
      "has_table_privilege(current_user,'audit_logs','TRUNCATE') AS truncate, "+
      "has_table_privilege(current_user,'audit_logs','DELETE') AS erase");
    assert.deepEqual(result.rows[0],{ddl:false,migrations:false,audit:false,truncate:false,erase:false});
  });

test('Concurrent redemption has one winner; replacement and expiry invalidate codes',async()=>{
  const old=await call('p1','createPairing');
  const {code}=await call('p1','createPairing');
  await call('c1','redeemPairing',{name:'Android',code:old.code},412);
  const responses=await Promise.all(['c1','c2'].map(user=>fetch(url+'/api/v1/redeemPairing',{method:'POST',
    headers:{...headers(user),'Content-Type':'application/json'},body:JSON.stringify({name:'Android',code})})));
  assert.deepEqual(responses.map(r=>r.status).sort(),[200,412]);
  const fresh=await call('p1','createPairing');
  await fixtures.query("UPDATE pairing_requests SET expires_at=now()-interval '1 second' WHERE parent_id=$1",[uid('p1')]);
  await call('c3','redeemPairing',{name:'Android',code:fresh.code},412);
  assert.equal((await call('p1','listDevices')).devices.length,1);
  assert.equal((await call('p2','listDevices')).devices.length,0);
});

test('Location grant, strict order, history, audit, revoke, relink isolation',async()=>{
  const {deviceId,linkId}=await pair('pg','cg');
  const device={deviceId},location={deviceId,linkId};
  await call('px','openLocation',device,403);
  await call('pg','getLocation',location,403);
  await call('pg','openLocation',device);
  assert.equal((await call('pg','getLocation',location)).point,null);
  // Host and Docker clocks can differ by a fraction of a second. This point is after pairing.
  const linkedAt=(await fixtures.query('SELECT linked_at FROM device_links WHERE link_id=$1',[linkId])).rows[0].linked_at;
  const point={linkId,latitude:10,longitude:106,accuracy:8,capturedAtMs:Math.max(Date.now(), +linkedAt+1)};
  await call('cg','publishLocation',point,403);
  await call('cg','heartbeat',{linkId,status:'live',sharing:true});
  await call('cg','publishLocation',{...point,latitude:999},400);
  await call('cg','publishLocation',point);
  await call('cg','publishLocation',point,409);
  assert.equal((await call('pg','getLocation',location)).point.capturedAtMs,point.capturedAtMs);
  const range={...location,fromMs:Date.now()-60000,toMs:Date.now()+60000};
  assert.equal((await call('pg','locationHistory',range)).points.length,1);
  await call('px','locationHistory',range,403);
  await fixtures.query("UPDATE device_links SET grant_expires_at=now()-interval '1 second' WHERE link_id=$1",[linkId]);
  await call('pg','getLocation',location,403);
  await call('px','unlinkDevice',device,403);
  await call('pg','unlinkDevice',device);
  const next=await pair('px','cg');
  await call('px','openLocation',device);
  await call('pg','getLocation',location,403);
  await call('px','getLocation',location,403);
  assert.equal((await call('px','getLocation',{deviceId,linkId:next.linkId})).point,null);
  await call('cg','heartbeat',{linkId,status:'live',sharing:true},403);
  assert.equal((await fixtures.query('SELECT 1 FROM location_history WHERE link_id=$1',[linkId])).rowCount,0);
  assert.ok((await fixtures.query("SELECT 1 FROM audit_logs WHERE device_id=$1 AND action='location.read'",[deviceId])).rowCount>=2);
});

test('Screen consent, TURN, peer-only WebSocket signaling, REST catch-up, unlink',async()=>{
  const {deviceId}=await pair('ps','cs');
  const fid=randomBytes(16).toString('base64url');
  await call('cs','registerInstallation',{fid});
  await call('px','requestScreen',{deviceId,quality:720},403);
  const child=await connect('cs'),parent=await connect('ps');
  try{
    const requested=wait(child,'screen');
    const {sessionId,notified}=await call('ps','requestScreen',{deviceId,quality:720});
    assert.equal(notified,true);assert.deepEqual(pushes.at(-1),{fid,sessionId});
    assert.equal((await requested).sessionId,sessionId);
    const body={sessionId};
    await call('px','getScreen',body,403);
    await call('ps','getIceServers',body,403);
    await call('cx','acceptScreen',body,403);
    await call('cs','acceptScreen',body);
    await call('cs','acceptScreen',body,409);
    assert.equal((await call('ps','getScreen',body)).status,'active');
    const {iceServers}=await call('ps','getIceServers',body);
    assert.ok(iceServers[1].credential);
    assert.deepEqual(iceServers[0].urls,['stun:turn.example.test:3479']);
    assert.deepEqual(iceServers[1].urls,['turn:turn.example.test:3479?transport=udp',
      'turn:turn.example.test:3479?transport=tcp','turns:turn.example.test:5349?transport=tcp']);
    const data={sessionId,messageId:'c0',type:'offer',data:JSON.stringify({generation:1,
      sdp:'v=0\r\nm=video 9 UDP/TLS/RTP/SAVPF 96\r\na=fingerprint:sha-256 AA\r\na=sendonly\r\n'})};
    const received=wait(parent,'signal'),ack=wait(child,'ack'),requestId=randomUUID();
    child.send(JSON.stringify({type:'sendSignal',requestTime:Date.now(),requestId,data}));
    assert.deepEqual(await ack,{type:'ack',requestId,ok:true});
    assert.equal((await received).message.data,data.data);
    await call('cs','signalScreen',data);
    await call('cs','signalScreen',{...data,data:data.data.replace('AA','AB')},409);
    await call('ps','signalScreen',{...data,messageId:'p1'},400);
    await call('px','listSignals',body,403);
    const {messages}=await call('ps','listSignals',body);
    assert.equal(messages.length,1);
    assert.equal((await call('ps','listSignals',{...body,afterSeq:messages[0].seq})).messages.length,0);
    await call('px','endScreen',body,403);
    const ended=wait(child,'screen');
    await call('ps','unlinkDevice',{deviceId});
    assert.equal((await ended).sessionId,sessionId);
    await call('cs','getIceServers',body,403);
    await call('ps','getScreen',body,403);
    assert.equal((await fixtures.query('SELECT 1 FROM signaling WHERE session_id=$1',[sessionId])).rowCount,0);
  }finally{child.terminate();parent.terminate();}
});

test('Expiry is enforced before cleanup; either party can end an active session',async()=>{
  const {deviceId}=await pair('pe','ce');
  const {sessionId}=await call('pe','requestScreen',{deviceId,quality:360});
  await fixtures.query("UPDATE screen_sessions SET expires_at=now()-interval '1 second' WHERE session_id=$1",[sessionId]);
  await call('ce','acceptScreen',{sessionId},409);
  await api.screen.cleanup();
  assert.equal((await call('pe','getScreen',{sessionId})).status,'ended');
  const second=await pair('pe','cend');
  const next=await call('pe','requestScreen',{deviceId:second.deviceId,quality:480});
  await call('cend','acceptScreen',{sessionId:next.sessionId});
  await call('cend','endScreen',{sessionId:next.sessionId});
  await call('pe','getIceServers',{sessionId:next.sessionId},403);
});
