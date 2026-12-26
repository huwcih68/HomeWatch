const {test}=require('node:test');
const assert=require('node:assert/strict');
const {validateSignal,routes,actionName}=require('../dist/contract');
const {openApi}=require('../dist/openapi');
const {Access}=require('../dist/auth');

test('OpenAPI and strictly validated actions have identical coverage',()=>{
  for(const key of Object.keys(routes)){
    assert.ok(openApi.paths['/api/v1/'+key].post);
    assert.equal(routes[key].input.safeParse({ownerId:'forged'}).success,false);
  }
  assert.throws(()=>actionName('constructor'));
  assert.throws(()=>actionName('__proto__'));
});

test('Only directional DTLS video SDP and bounded ICE are accepted',()=>{
  const base='v=0\r\nm=video 9 UDP/TLS/RTP/SAVPF 96\r\na=fingerprint:sha-256 AA\r\na=sendonly';
  const offer=sdp=>({messageId:'c0',type:'offer',data:JSON.stringify({generation:1,sdp})});
  validateSignal(offer(base),true);
  for(const invalid of [base+'\r\nm=audio 9 RTP/AVP 0',base+'\r\nm=application 9 UDP/DTLS/SCTP webrtc-datachannel',
    base.replace('sendonly','sendrecv'),base.replace('UDP/TLS/',''),base.replace('fingerprint','x')]) {
    assert.throws(()=>validateSignal(offer(invalid),true));
  }
  assert.throws(()=>validateSignal(offer(base),false));
  assert.throws(()=>validateSignal({messageId:'p1',type:'candidate',data:JSON.stringify({
    generation:1,mid:'0',index:0,sdp:'candidate:x\na=sendrecv'
  })},false));
});

test('Missing credentials and stale timestamps fail before storage',async()=>{
  const access=new Access({},null);
  await assert.rejects(access.authenticate({},'x',1),{status:401});
  await assert.rejects(access.consume({},require('node:crypto').randomUUID(),'1000000000000','x',1),{status:400});
});
