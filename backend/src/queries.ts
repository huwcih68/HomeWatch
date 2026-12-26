import { randomInt } from 'node:crypto';
import { PoolClient } from 'pg';
import { Principal } from './auth';
import { allowed } from './errors';
import { Link } from './storage';

export function randomId(length=20, alphabet='0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ') {
  return Array.from({length},()=>alphabet[randomInt(alphabet.length)]).join('');
}

export async function linked(tx:PoolClient, actor:Principal, deviceId:string):Promise<Link> {
  const result = await tx.query<Link>(
    'SELECT d.*,l.link_id,l.parent_id,l.linked_at,l.grant_expires_at FROM device_links l JOIN devices d USING(device_id) '+
    'WHERE l.device_id=$1 AND '+(actor.role==='parent'?'l.parent_id':'l.device_id')+'=$2 FOR UPDATE OF l,d',
    [deviceId,actor.uid]);
  allowed(result.rowCount);
  return result.rows[0];
}

export async function account(tx:PoolClient, actor:Principal) {
  await tx.query('INSERT INTO users(uid,role) VALUES ($1,$2) ON CONFLICT DO NOTHING',[actor.uid,actor.role]);
  const current = (await tx.query('SELECT role FROM users WHERE uid=$1',[actor.uid])).rows[0];
  allowed(current?.role===actor.role);
}

export async function lockUid(tx:PoolClient, uid:string) {
  await tx.query('SELECT pg_advisory_xact_lock(hashtextextended($1,42))',[uid]);
}
