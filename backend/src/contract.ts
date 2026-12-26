import { z } from 'zod';
import { valid } from './errors';

const id = z.string().regex(/^[a-zA-Z0-9_-]{1,128}$/);
const key = z.string().regex(/^[A-Za-z0-9]{20}$/);
const ms = z.int().positive();
const name = z.string().trim().min(1).max(64).regex(/^[^\p{Cc}\p{Cf}]+$/u);
const code = z.string().regex(/^[A-Z2-9]{10}$/);
const quality = z.union([z.literal(360),z.literal(480),z.literal(720),z.literal(1080)]);
const status = z.string().regex(/^[a-zA-Z0-9_-]{1,40}$/);
const point = z.strictObject({
  latitude:z.number().min(-90).max(90), longitude:z.number().min(-180).max(180),
  accuracy:z.number().positive().max(5000), capturedAtMs:ms
});
const device = z.strictObject({deviceId:id});
const session = z.strictObject({sessionId:key});
const location = device.extend({linkId:key});
const ok = z.strictObject({ok:z.literal(true)});
const empty = z.strictObject({});
const payload = z.strictObject({
  messageId:z.string().regex(/^[cp](0|[1-9][0-9]?|[1-4][0-9]{2})$/),
  type:z.enum(['offer','answer','candidate']),data:z.string().min(1).max(65536)
});
const signal = payload.extend({senderId:id,seq:z.int().positive()});
const ice = z.strictObject({urls:z.array(z.string()), username:z.string(),credential:z.string()});
const detail = device.extend({linkId:key, name,lastSeenMs:ms,sharing:z.boolean(),status,sessionId:key.nullable()});

type Role = 'parent' | 'child' | 'either';
function route<I extends z.ZodType, O extends z.ZodType>(role: Role, limit: number, input:I, output:O) {
  return {role,limit,input,output};
}
export const routes = {
  listDevices: route('either',90,empty,z.strictObject({devices:z.array(detail)})),
  createPairing: route('parent',5,empty,z.strictObject({code,expiresAtMs:ms})),
  redeemPairing: route('child',6,z.strictObject({code,name}),device),
  registerInstallation: route('child',10,z.strictObject({fid:z.string().regex(/^[a-zA-Z0-9_-]{22}$/)}),ok),
  unlinkDevice: route('either',10,device,ok),
  heartbeat: route('child',30,z.strictObject({linkId:key,sharing:z.boolean(),status}),ok),
  publishLocation: route('child',30,point.extend({linkId:key}),ok),
  openLocation: route('parent',30,device,z.strictObject({linkId:key,expiresAtMs:ms})),
  getLocation: route('parent',90,location,z.strictObject({point:point.nullable()})),
  locationHistory: route('parent',60,location.extend({fromMs:ms,toMs:ms,afterMs:ms.optional()}),
    z.strictObject({points:z.array(point),nextAfterMs:ms.nullable()})),
  requestScreen: route('parent',4,device.extend({quality}),session.extend({notified:z.boolean()})),
  getScreen: route('either',90,session,session.extend({deviceId:id,parentId:id,quality,
    status:z.enum(['requested','active','ended']),expiresAtMs:ms})),
  acceptScreen: route('child',8,session,z.strictObject({expiresAtMs:ms})),
  endScreen: route('either',15,session,ok),
  getIceServers: route('either',12,session,z.strictObject({iceServers:z.array(ice)})),
  signalScreen: route('either',180,payload.extend({sessionId:key}),ok),
  listSignals: route('either',180,session.extend({afterSeq:z.int().nonnegative().optional()}),
    z.strictObject({messages:z.array(signal)})),
};
export type Action = keyof typeof routes;
export type Body<A extends Action> = z.infer<typeof routes[A]['input']>;
export function actionName(input: string): Action {
  valid(Object.hasOwn(routes,input));
  return input as Action;
}
export const wireSignal = z.strictObject({type:z.literal('sendSignal'),requestTime:ms,
  requestId:z.uuidv4(),data:routes.signalScreen.input});

export function validateSignal(input:Body<'signalScreen'>, child:boolean) {
  valid(input.messageId.startsWith(child ? 'c' : 'p'));
  valid(input.type === 'candidate' || input.type === (child ? 'offer' : 'answer'));
  const candidate = input.type === 'candidate';
  const base = z.strictObject({generation:z.int().min(1).max(256),sdp:z.string().min(1).max(65536)});
  const schema = candidate ? base.extend({mid:z.literal('0'),index:z.literal(0)}) : base;
  let value: unknown;
  try { value = JSON.parse(input.data); } catch { valid(false); }
  const result = schema.safeParse(value);
  valid(result.success);
  const sdp = result.data.sdp;
  valid(!sdp.includes('\x00'));
  if (candidate) {
    valid(input.data.length <= 4096 && /^candidate:[^\r\n]+$/.test(sdp));
  } else {
    const lines = sdp.split(/\r\n|\r|\n/).map(line=>line.trim());
    const media = lines.filter(line=>line.startsWith('m='));
    const directions = lines.filter(line=>/^a=(sendonly|recvonly|sendrecv|inactive)$/.test(line));
    valid(media.length===1 && /^m=video \d+ UDP\/TLS\/RTP\/SAVPF /.test(media[0]));
    valid(lines.some(line=>line.startsWith('a=fingerprint:')));
    valid(directions.length===1 && directions[0] === (child?'a=sendonly':'a=recvonly'));
  }
}
