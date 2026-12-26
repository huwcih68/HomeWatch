import { Pool, PoolClient } from 'pg';
import { createClient } from 'redis';
import { Settings } from './config';

export type Hint = {type: 'devices' | 'location' | 'screen' | 'signal'; deviceId: string; sessionId?: string; seq?: number};
type Notice = {uid: string; event: Hint};
export class Storage {
  readonly pool;
  readonly redis;
  private readonly subscriber;
  onHint?: (notice: Notice) => void;

  constructor(config: Settings) {
    this.pool = new Pool({connectionString:config.DATABASE_URL, max:16,
      connectionTimeoutMillis:5000, idleTimeoutMillis:30_000, statement_timeout:10_000, lock_timeout:5000});
    this.pool.on('error', () => console.error('PostgreSQL connection lost'));
    this.redis = createClient({url:config.REDIS_URL, disableOfflineQueue:true});
    this.subscriber = this.redis.duplicate();
    for (const connection of [this.redis,this.subscriber]) {
      connection.on('error', () => console.error('Redis connection unavailable'));
    }
  }

  async start() {
    await this.pool.query('SELECT 1 FROM device_links LIMIT 0');
    await Promise.all([this.redis.connect(), this.subscriber.connect()]);
    await this.subscriber.subscribe('follow:events', raw => {
      try { this.onHint?.(JSON.parse(raw)); } catch { /* Reject invalid internal messages. */ }
    });
  }

  async healthy() {
    if (!this.redis.isReady || !this.subscriber.isReady) return false;
    await Promise.all([this.pool.query('SELECT 1'),this.redis.ping()]);
    return true;
  }

  async close() {
    if (this.subscriber.isOpen) this.subscriber.destroy();
    if (this.redis.isOpen) this.redis.destroy();
    await this.pool.end();
  }

  async transaction<T>(run: (client: PoolClient, emit: (uid: string, event: Hint) => void) => Promise<T>): Promise<T> {
    const client = await this.pool.connect();
    const hints: Notice[] = [];
    let output: T;
    try {
      await client.query('BEGIN');
      output = await run(client, (uid,event) => hints.push({uid,event}));
      await client.query('COMMIT');
    } catch (error) {
      await client.query('ROLLBACK');
      throw error;
    } finally { client.release(); }
    // Notification loss never rolls back a committed write. Clients resync from SQL on reconnect.
    await Promise.all(hints.map(hint => this.redis.publish('follow:events', JSON.stringify(hint))))
      .catch(() => console.warn('Realtime notification unavailable'));
    return output;
  }
}

export type Emit = (uid: string, event: Hint) => void;
export type Link = {
  device_id:string; link_id:string; parent_id:string; linked_at:Date; name:string;
  last_seen:Date; sharing:boolean; status:string; next_request_at:Date|null;
  grant_expires_at:Date|null; fid:string|null;
};
export function notifyLink(emit: Emit, link: Link, type: Hint['type'], sessionId?: string) {
  const event = {type,deviceId:link.device_id,sessionId};
  emit(link.parent_id,event);
  emit(link.device_id,event);
}
export async function audit(tx: PoolClient, actor: string, action: string, deviceId: string, sessionId?: string) {
  await tx.query('INSERT INTO audit_logs(actor_id,action,device_id,session_id) VALUES ($1,$2,$3,$4)',
    [actor,action,deviceId,sessionId ?? null]);
}
