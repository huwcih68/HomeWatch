import 'reflect-metadata';
import { Body, Controller, Get, Headers, HttpCode, Module, Param, Post } from '@nestjs/common';
import { NestFactory } from '@nestjs/core';
import { NestExpressApplication } from '@nestjs/platform-express';
import { IncomingHttpHeaders } from 'node:http';
import helmet from 'helmet';
import * as swagger from 'swagger-ui-express';
import { Access, firebaseIdentity, Identity, Principal } from './auth';
import { settings, Settings } from './config';
import { actionName, routes } from './contract';
import { ApiError, ErrorFilter, allowed, valid } from './errors';
import { Events } from './events';
import { Family } from './family';
import { openApi } from './openapi';
import { Screen } from './screen';
import { Storage } from './storage';

@Controller()
class Api {
  constructor(private readonly access:Access,private readonly db:Storage,
    private readonly family:Family,private readonly screen:Screen) {}

  @Get('health')
  async health() {
    if(!await this.db.healthy()) throw new ApiError(503,'unavailable','Chưa sẵn sàng.');
    return {ok:true};
  }

  @Get('openapi.json')
  openApi() {return openApi;}

  @Post('api/v1/:action')
  @HttpCode(200)
  async invoke(@Param('action') name:string,@Headers() headers:IncomingHttpHeaders,@Body() body:unknown) {
    const action=actionName(name),route=routes[action];
    const actor=await this.access.authenticate(headers,action,route.limit);
    allowed(route.role==='either'||route.role===actor.role);
    const args=route.input.safeParse(body);
    valid(args.success);
    // Only the explicit action registry is public. Validate responses to avoid accidental field disclosure.
    const service=Object.hasOwn(Family.prototype,action)?this.family:this.screen;
    const methods=service as unknown as Record<string,(p:Principal,input:unknown)=>Promise<unknown>>;
    return route.output.parse(await methods[action](actor,args.data));
  }
}

@Module({})
class AppModule {}

export async function createServer(config:Settings,identity:Identity) {
  const db=new Storage(config);
  await db.start();
  const access=new Access(identity,db),family=new Family(db),screen=new Screen(db,config,identity);
  const app=await NestFactory.create<NestExpressApplication>({
    module:AppModule,controllers:[Api],
    providers:[db,access,family,screen].map(instance=>({provide:instance.constructor,useValue:instance}))
  },{logger:['error','warn']});
  app.disable('x-powered-by');
  app.use(helmet({contentSecurityPolicy:{directives:{'script-src':["'self'"],'img-src':["'self'",'data:']}}}));
  app.use((_req:unknown,res:{set:(key:string,value:string)=>void},next:()=>void)=>{res.set('Cache-Control','no-store');next();});
  app.useBodyParser('json',{limit:'160kb',strict:true});
  app.useGlobalFilters(new ErrorFilter());
  app.use('/docs',swagger.serve,swagger.setup(openApi,{swaggerOptions:{persistAuthorization:false,validatorUrl:null}}));
  await app.init();
  const events=new Events(app.getHttpServer(),db,access,screen);
  let sweeping=false;
  const sweep=async()=>{
    if(sweeping)return;
    sweeping=true;
    try {await screen.cleanup();} catch {console.error('Retention job failed');}
    finally {sweeping=false;}
  };
  const timer=setInterval(()=>void sweep(),30_000);
  void sweep();
  return {app,db,screen,async close(){
    clearInterval(timer);events.close();await app.close();await db.close();await identity.close();
  }};
}

async function main() {
  const config=settings();
  const server=await createServer(config,firebaseIdentity(config));
  await server.app.listen(config.PORT,'0.0.0.0');
  let stopping=false;
  const stop=async()=>{if(stopping)return;stopping=true;await server.close();};
  process.once('SIGTERM',stop);
  process.once('SIGINT',stop);
}
if(require.main===module) void main().catch(()=>{console.error('API failed to start. Check settings, migrations and dependencies.');process.exit(1);});
