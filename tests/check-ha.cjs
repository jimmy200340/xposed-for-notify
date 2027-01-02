const fs=require('fs'), path=require('path'),vm=require('vm');
const project=process.argv[2]||path.resolve(__dirname,'..');
const source=dir=>fs.readFileSync(path.join(project,'zepp_ha_lights',dir,'index.js'),'utf8').replace(/^import .*$/gm,'');
const check=(name,ok,result)=>console.log((ok?'PASS ':'FAIL ')+name+' -> '+JSON.stringify(result));
let service, page, response, request;
vm.runInNewContext(source('app-side'),{
    settings:{settingsStorage:{getItem:key=>({ha_url:'https://mock.invalid',ha_token:'test'})[key]}},
    BaseSideService:s=>s,AppSideService:s=>{service=s;},fetch:async req=>{request=req;return response;}
});
vm.runInNewContext(source('page'),{BasePage:s=>s, Page:s=>{page=s;}});
async function toggle(status,body,target){
    response={status,body};
    let result;
    await service.onRequest({method:'HA_TOGGLE_LIGHT',params:{entity_id:'light.test',target_on:target}},(_,r)=>{result=r;});
    return result;
}
(async()=>{
    let r=await toggle(401,'{"message":"Unauthorized"}',true);
    check("reject HTTP 401 error",!r.ok,r);
    r=await toggle(200,[{entity_id:"light.test",state:"off"}],false);
    check("use explicit turn_off target",request.url.endsWith('/turn_off'),request.url);
    check("parse matching service response",r.ok&&r.on===false,r);
    let item={on:false,id:'light.test'}, shown, pending={};
    page.state.lights=[item];
    page.renderBody=()=>{};page.updateCardVisual=(_,on)=>{shown=on;};
    page.request=req=>new Promise(resolve=>{pending[req.method]=resolve;});
    page.toggleLight(item); page.fetchLights();
    if(pending.HA_GET_LIGHTS)pending.HA_GET_LIGHTS({ok:true,lights:[{...item}]});
    await Promise.resolve();
    pending.HA_TOGGLE_LIGHT({ok:true,on:true});await Promise.resolve();
    check("refresh during toggle keeps list and card consistent",page.state.lights[0].on===shown,{shown,stored:page.state.lights[0].on,status:page.state.statusText});
})().catch(e=>{console.error(e);process.exitCode=1;});
