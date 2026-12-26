import { IncomingHttpHeaders } from 'node:http';
import { applicationDefault, initializeApp, deleteApp } from 'firebase-admin/app';
import { getAuth } from 'firebase-admin/auth';
import { getAppCheck } from 'firebase-admin/app-check';
import { getMessaging } from 'firebase-admin/messaging';
import { Settings } from './config';
import { ApiError, allowed, tooMany, unauthorized, valid } from './errors';
import type { Storage } from './storage';

export interface Principal {uid: string; role: 'parent' | 'child'; expiresAtMs: number}
export interface Identity {
  verify(token: string, appCheck?: string): Promise<Principal>;
  notify(fid: string, sessionId: string): Promise<boolean>;
  close(): Promise<void>;
}

export function firebaseIdentity(config: Settings): Identity {
  const app = initializeApp({ projectId: config.FIREBASE_PROJECT_ID, credential: applicationDefault() });
  return {
    async verify(token, appCheck) {
      const check = config.FIREBASE_APP_ID;
      if (check && !appCheck) unauthorized();
      const [id, proof] = await Promise.all([
        getAuth(app).verifyIdToken(token, true),
        check && appCheck ? getAppCheck(app).verifyToken(appCheck) : undefined,
      ]).catch(unauthorized);
      if (check) allowed(proof?.appId === check);
      const provider = id.firebase.sign_in_provider;
      allowed(provider === 'password' || provider === 'anonymous');
      allowed(/^[A-Za-z0-9_-]{1,128}$/.test(id.uid));
      return {uid:id.uid, role: provider === 'password' ? 'parent' : 'child',
        expiresAtMs: Math.min(id.exp, proof?.token.exp ?? id.exp) * 1000};
    },
    async notify(fid, sessionId) {
      try {
        await getMessaging(app).send({fid, data:{sessionId}, android:{
          priority:'high', ttl:90_000, restrictedPackageName:'vn.edu.course.follow'
        }});
        return true;
      } catch {
        console.warn('FCM delivery unavailable');
        return false;
      }
    },
    async close() { await deleteApp(app); }
  };
}

export class Access {
  constructor(readonly identity: Identity, private readonly storage: Storage) {}

  async authenticate(headers: IncomingHttpHeaders, action: string, max: number) {
    const bearer = /^Bearer ([^\s,]{1,8192})$/.exec(headers.authorization ?? '');
    if (!bearer) unauthorized();
    const appCheck = headers['x-firebase-appcheck'];
    valid(appCheck === undefined || typeof appCheck === 'string');
    const actor = await this.identity.verify(bearer[1], appCheck);
    await this.consume(actor, headers['x-request-id'], headers['x-request-time'], action, max);
    return actor;
  }

  async consume(actor: Principal, nonce: unknown, timestamp: unknown, action: string, max: number) {
    valid(typeof nonce === 'string' && /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i.test(nonce));
    valid(typeof timestamp === 'string' && /^\d{13}$/.test(timestamp));
    if (Math.abs(Date.now() - Number(timestamp)) > 120_000) {
      throw new ApiError(400,'invalid-argument','Kiểm tra ngày giờ trên thiết bị.');
    }
    if (actor.expiresAtMs <= Date.now()) unauthorized();
    const redis = this.storage.redis;
    // The nonce must outlive the complete time window, including allowed future skew.
    const ok = await redis.set('follow:nonce:' + actor.uid + ':' + nonce.toLowerCase(), '1', {NX:true, EX:250});
    if (!ok) throw new ApiError(409,'already-exists','Yêu cầu đã được xử lý.');
    const count = await redis.eval(
      "local n=redis.call('INCR',KEYS[1]); if n==1 then redis.call('EXPIRE',KEYS[1],60) end; return n",
      {keys:['follow:rate:' + actor.uid + ':' + action], arguments:[]}
    );
    if (Number(count)>max) tooMany();
  }
}
