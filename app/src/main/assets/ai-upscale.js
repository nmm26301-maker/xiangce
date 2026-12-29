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
 function refresh(){
  const p=photoSet[photoAt];
  button.hidden=!p||isVideo(p)||!originalReference(p);
 }
 const previous=updatePhotoViewer;
 updatePhotoViewer=function(){previous.apply(this,arguments);refresh();};
 button.onclick=()=>{
  const p=photoSet[photoAt],id=originalReference(p);
  if(!id||isVideo(p))return;
  const b=originalBook(p);
  let target=b?.id||'';
  if(target==='daily')target=validPhotoDate(p.date)?'day:'+p.date:'';
  if(b&&b.id!=='daily'&&b.pages.length>=ALBUM_PAGE_LIMIT)target='';
  try{AiUpscale.open(id,target,p.date||'',p.filename||'FlipYear',p.originalSha256||'',p.originalBytes||0);}
  catch{showToast('无法打开 AI 高清化，请检查设备支持情况。',true);}
 };
 refresh();
})();
