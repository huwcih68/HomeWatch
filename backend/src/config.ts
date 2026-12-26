import { z } from 'zod';
import { readFileSync } from 'node:fs';
import { createPrivateKey } from 'node:crypto';

const environment = z.object({
  PORT: z.coerce.number().int().min(1).max(65535).default(3000),
  DATABASE_URL: z.string().regex(/^postgres(ql)?:\/\//),
  REDIS_URL: z.string().regex(/^rediss?:\/\//),
  FIREBASE_PROJECT_ID: z.string().min(1),
  FIREBASE_APP_ID: z.string().min(1),
  GOOGLE_APPLICATION_CREDENTIALS: z.string().min(1),
  TURN_HOST: z.string().max(253).regex(/^[a-zA-Z0-9.-]+$/),
  TURN_PORT: z.coerce.number().int().min(1024).max(65535).refine(port=>port!==5349).default(3478),
  TURN_SECRET: z.string().min(32),
});
export type Settings = z.infer<typeof environment>;
export function settings(): Settings {
  if (process.env.FIREBASE_AUTH_EMULATOR_HOST) throw new Error('Auth emulator must not be used by this server');
  const result = environment.safeParse(process.env);
  if (!result.success) throw new Error('Missing or invalid settings: ' +
    result.error.issues.map(issue => issue.path[0]).join(', '));
  const cfg=result.data;
  try {
    const source=JSON.parse(readFileSync(cfg.GOOGLE_APPLICATION_CREDENTIALS,'utf8'));
    if(source.type!=='service_account'||source.project_id!==cfg.FIREBASE_PROJECT_ID||
      typeof source.client_email!=='string'||!source.client_email.endsWith('.gserviceaccount.com')||
      typeof source.private_key!=='string'||createPrivateKey(source.private_key).asymmetricKeyType!=='rsa') {
      throw new Error();
    }
  } catch {throw new Error('Invalid Firebase service account or project mismatch');}
  return cfg;
}
