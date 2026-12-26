import { writeFileSync } from 'node:fs';
import { z } from 'zod';
import { routes } from './contract';

function json(schema:z.ZodType) {
  const {$schema: _, ...result} = z.toJSONSchema(schema, {target:'draft-2020-12'});
  return {'application/json':{schema:result}};
}
const requestHeaders = [
  {name:'X-Request-Id',in:'header',required:true,schema:{type:'string',format:'uuid'},description:'UUID v4, one use'},
  {name:'X-Request-Time',in:'header',required:true,schema:{type:'string',pattern:'^[0-9]{13}$'},description:'Unix milliseconds, ±120 seconds'}
];
const operations = Object.entries(routes).map(([name,route])=>['/api/v1/'+name,{
  post:{operationId:name,tags:[route.role],summary:name,
    description:'Role '+route.role+'. Limit '+route.limit+' requests per UID per minute.',
    parameters:requestHeaders,requestBody:{required:true,content:json(route.input)},
    responses:{200:{description:'Success',content:json(route.output)},
      default:{description:'400 invalid input, 401 authentication, 403 permission, 409 conflict, 412 expired code, 429 rate, 503 unavailable',
        content:json(z.strictObject({code:z.string(),message:z.string()}))}}}
}]);
export const openApi = {
  openapi:'3.1.0', info:{title:'Follow API',version:'1.0.0',
    description:'All private requests require Firebase ID token, Firebase App Check, unique request ID and timestamp. Use HTTPS/WSS.'},
  components:{securitySchemes:{firebase:{type:'http',scheme:'bearer',bearerFormat:'Firebase ID token'},
    appCheck:{type:'apiKey',in:'header',name:'X-Firebase-AppCheck'}}},
  security:[{firebase:[],appCheck:[]}],
  paths:{...Object.fromEntries(operations),
    '/health':{get:{security:[],summary:'Dependency readiness',responses:{200:{description:'Ready'},503:{description:'Unavailable'}}}},
    '/api/v1/events':{get:{summary:'WebSocket upgrade',parameters:requestHeaders,
      description:'Same headers as REST. Receive ready, devices, location, screen and signal events for this UID. Send {type:sendSignal,requestId,requestTime,data:signalScreen input} and receive {type:ack,requestId,ok}. On reconnect, refresh REST snapshots and listSignals.',
      responses:{101:{description:'Switching protocols'},401:{description:'Authentication required'}}}}}
};
if (require.main === module) writeFileSync('openapi.json',JSON.stringify(openApi,null,2)+'\n');
