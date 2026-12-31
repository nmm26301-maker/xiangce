/* Android-only entry, installed after the local viewer's scripts have loaded. */
(function(){
 'use strict';
 if(window.__flipyearAiInstalled||!globalThis.AiUpscale?.open||typeof originalReference!=='function')return;
 const actions=document.getElementById('originalActions');
 if(!actions)return;
 window.__flipyearAiInstalled=true;
 const button=document.createElement('button');
 button.type='button';button.className='secondary';button.id='enhanceOriginal';
 button.textContent='AI 高清化';button.hidden=true;
 actions.insertBefore(button,actions.firstChild);
 const auto=document.createElement('button');
 auto.type='button';auto.className='primary';auto.id='autoRetouchOriginal';
 auto.textContent='自动修图';auto.hidden=true;
 if(typeof AiUpscale.retouch==='function')actions.insertBefore(auto,button);
 const pixels=document.createElement('button');
 pixels.type='button';pixels.className='secondary';pixels.id='pixelZoom';pixels.textContent='高清放大';pixels.hidden=true;
 if(typeof AiUpscale.pixels==='function')actions.insertBefore(pixels,button);
 pixels.onclick=()=>{
  const p=photoSet[photoAt],id=originalReference(p);
  if(id&&!isVideo(p))AiUpscale.pixels(id);
 };
 const batch=document.createElement('button');
 batch.type='button';batch.className='secondary';batch.id='enhanceBatch';batch.textContent='批量高清化';batch.hidden=true;
 if(typeof AiUpscale.openBatch==='function')actions.insertBefore(batch,button.nextSibling);
 batch.onclick=()=>{
  const current=photoSet[photoAt], entries=[], seen=new Set();
  const ordered=[current,...photoSet];
  for(const p of ordered){
   if(!p||isVideo(p))continue;
   const id=originalReference(p);
   if(!id||seen.has(id))continue;
   seen.add(id);entries.push({id,name:String(p.filename||'FlipYear').slice(0,180),date:String(p.date||"").slice(0,10),hash:String(p.originalSha256||'').slice(0,80),bytes:Number(p.originalBytes)||0,selected:p===current});
   if(entries.length>=200)break;
  }
  const book=originalBook(current);
  const books=(state?.books||[]).filter(b=>b?.id&&b.id!=='daily'&&Array.isArray(b.pages)&&b.pages.length<ALBUM_PAGE_LIMIT)
   .map(b=>({id:b.id,title:String(b.title||'未命名相册').slice(0,60),room:ALBUM_PAGE_LIMIT-b.pages.length,current:b.id===book?.id}))
   .sort((a,b)=>Number(b.current)-Number(a.current)).slice(0,200);
  try{AiUpscale.openBatch(JSON.stringify({entries,books}));}catch{showToast('无法打开批量高清化。',true);}
 };

 function refresh(){
  const p=photoSet[photoAt];
  button.hidden=!p||isVideo(p)||!originalReference(p);
  pixels.hidden=button.hidden||typeof AiUpscale.pixels!=="function";
  auto.hidden=button.hidden||typeof AiUpscale.retouch!=="function";
  batch.hidden=!p||typeof AiUpscale.openBatch!=="function";
 }
 const previous=updatePhotoViewer;
 updatePhotoViewer=function(){previous.apply(this,arguments);refresh();};
 button.onclick=()=>openEditor(false);
 auto.onclick=()=>openEditor(true);
 function openEditor(retouch){
  const p=photoSet[photoAt],id=originalReference(p);
  if(!id||isVideo(p))return;
  const b=originalBook(p);
  let target=b?.id||'';
  if(target==='daily')target=validPhotoDate(p.date)?'day:'+p.date:'';
  if(b&&b.id!=='daily'&&b.pages.length>=ALBUM_PAGE_LIMIT)target='';
  try{if(retouch)AiUpscale.retouch(id,target,p.date||'',p.filename||'FlipYear',p.originalSha256||'',p.originalBytes||0);
      else AiUpscale.open(id,target,p.date||'',p.filename||'FlipYear',p.originalSha256||'',p.originalBytes||0);}
  catch{showToast('无法打开 AI 高清化，请检查设备支持情况。',true);}
 };
 refresh();
})();
