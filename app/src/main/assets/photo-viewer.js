/* Viewer integration. Pan/zoom geometry is provided by unmodified MIT Panzoom. */
'use strict';
let photoZoomLimit=4,photoZoom=null,photoViewerFocus=null,photoZoomFrame=0;
const photoViewport=$('photoViewport'),fullPhoto=$('fullPhoto');
const photoLoadStatus=$('photoLoadStatus');
let photoLoadTimer=0;
function destroyPhotoZoom(){
 cancelAnimationFrame(photoZoomFrame);
 if(photoZoom){photoZoom.destroy();photoZoom.resetStyle();photoZoom=null;}
 fullPhoto.style.transform='';fullPhoto.style.transition='';
 $('photoZoomValue').textContent='100%';
 for(const id of ['photoZoomIn','photoZoomOut','photoZoomReset'])$(id).disabled=true;
}
// CSS interpolation plus containment reads a partly animated bounding box. Keep
// zoom steps immediate, so rapid reset and resize always use the true geometry.
function resetPhotoZoom(){if(photoZoom)photoZoom.reset({animate:false});}
function syncPhotoZoom(){
 if(!photoZoom)return;
 const scale=photoZoom.getScale();
 $('photoZoomValue').textContent=Math.round(scale*100)+'%';
 $('photoZoomIn').disabled=scale>=photoZoomLimit-.01;
 $('photoZoomOut').disabled=scale<=1+.01;
 $('photoZoomReset').disabled=scale<=1+.01;
}
function initPhotoZoom(){
 if($('photoViewer').hidden||!fullPhoto.naturalWidth)return;
 destroyPhotoZoom();
 photoZoom=Panzoom(fullPhoto,{minScale:1,maxScale:photoZoomLimit,contain:'outside',panOnlyWhenZoomed:true,pinchAndPan:false,canvas:true,duration:reduced()?0:180});
 photoZoomFrame=requestAnimationFrame(syncPhotoZoom);
}
function finishPhotoLoading(){
 clearTimeout(photoLoadTimer);
 photoViewport.classList.remove('photo-loading');
 photoLoadStatus.hidden=true;
}
function showLoadedPhoto(){
 if($('photoViewer').hidden||!fullPhoto.complete||!fullPhoto.naturalWidth||fullPhoto.currentSrc!==fullPhoto.src)return;
 finishPhotoLoading();
 initPhotoZoom();
}
function requestPhotoSource(source){
 fullPhoto.src=source;
 // A duplicate or cached photo can already be complete without another load event.
 if(fullPhoto.complete&&fullPhoto.naturalWidth&&fullPhoto.currentSrc===fullPhoto.src){
  photoZoomFrame=requestAnimationFrame(showLoadedPhoto);
 }
}
fullPhoto.addEventListener('load',showLoadedPhoto);
fullPhoto.addEventListener('error',destroyPhotoZoom);
fullPhoto.addEventListener('panzoomchange',syncPhotoZoom);
$('photoZoomIn').onclick=()=>photoZoom?.zoomIn({animate:false});
$('photoZoomOut').onclick=()=>photoZoom?.zoomOut({animate:false});
$('photoZoomReset').onclick=resetPhotoZoom;
photoViewport.addEventListener('wheel',e=>photoZoom?.zoomWithWheel(e),{passive:false});
function togglePhotoZoom(point){
 if(!photoZoom)return;
 if(photoZoom.getScale()>1.01)resetPhotoZoom();
 else photoZoom.zoomToPoint(2.5,point,{animate:false});
}
let photoPointerType='mouse';
photoViewport.addEventListener('dblclick',e=>{e.preventDefault();if(photoPointerType==='mouse')togglePhotoZoom(e);});
// Pointer Events are also used by the upstream engine. Track maximum displacement,
// not just release position, so a drag that returns to its origin is never a tap.
function bindPhotoTap(host,selector,onTap){
 let start=null,lastPointerAt=-Infinity;
 host.addEventListener('pointerdown',e=>{
  lastPointerAt=performance.now();
  if(!e.isPrimary||e.button!==0){start=null;return;}
  const target=e.target.closest(selector);
  start=target?{id:e.pointerId,x:e.clientX,y:e.clientY,target}:null;
 },true);
 host.addEventListener('pointermove',e=>{if(start&&e.pointerId===start.id&&Math.hypot(e.clientX-start.x,e.clientY-start.y)>8)start=null;},true);
 host.addEventListener('pointercancel',()=>start=null,true);
 host.addEventListener('pointerup',e=>{
  const tap=start;start=null;
  if(!tap||tap.id!==e.pointerId||!tap.target.isConnected||Math.hypot(e.clientX-tap.x,e.clientY-tap.y)>8)return;
  onTap(tap.target,e);
 },true);
 host.addEventListener('keydown',e=>{
  const target=e.target.closest(selector);
  if(target&&(e.key==='Enter'||e.key===' ')){e.preventDefault();e.stopImmediatePropagation();onTap(target,e);}
 },true);
 // Screen readers may activate a control with a click and no pointer/key events.
 host.addEventListener('click',e=>{
  const target=e.target.closest(selector);
  if(e.detail===0&&target?.matches('button,[role="button"]')&&performance.now()-lastPointerAt>500)onTap(target,e);
 });
}
const photoPointers=new Set();
let lastPhotoTap=null,photoSwipe=null,photoSwipeReturn=null;
const canSwipePhoto=()=>!photoZoom||photoZoom.getScale()<=1.01;
function resetPhotoSwipe(){
 photoSwipe=null;
 photoSwipeReturn?.cancel();
 photoSwipeReturn=null;
 fullPhoto.style.translate='';
}
photoViewport.addEventListener('pointerdown',e=>{
 photoPointerType=e.pointerType;
 resetPhotoSwipe();
 photoPointers.add(e.pointerId);
 if(photoPointers.size>1){lastPhotoTap=null;return;}
 if(e.pointerType!=='touch'||!e.isPrimary||!canSwipePhoto()||photoSet.length<2)return;
 photoSwipe={id:e.pointerId,x:e.clientX,y:e.clientY,width:photoViewport.clientWidth,horizontal:false,offset:0};
},true);
photoViewport.addEventListener('pointermove',e=>{
 const swipe=photoSwipe;
 if(swipe?.id!==e.pointerId)return;
 if(!canSwipePhoto()){resetPhotoSwipe();return;}
 const dx=e.clientX-swipe.x,dy=e.clientY-swipe.y;
 if(!swipe.horizontal){
  if(Math.hypot(dx,dy)<10)return;
  lastPhotoTap=null;
  if(Math.abs(dx)<Math.abs(dy)*1.25){resetPhotoSwipe();return;}
  swipe.horizontal=true;
 }
 const atEdge=dx>0?photoAt===0:photoAt===photoSet.length-1;
 swipe.offset=Math.sign(dx)*Math.min(Math.abs(dx)*(atEdge?0.2:1),swipe.width/2);
 if(!reduced())fullPhoto.style.translate=swipe.offset+'px';
},true);
bindPhotoTap(photoViewport,'#fullPhoto',(target,e)=>{
 if(e.pointerType==='mouse'||photoPointers.size>1)return;
 const now=performance.now();
 if(lastPhotoTap&&now-lastPhotoTap.time<320&&Math.hypot(e.clientX-lastPhotoTap.x,e.clientY-lastPhotoTap.y)<30){lastPhotoTap=null;togglePhotoZoom(e);}
 else lastPhotoTap={time:now,x:e.clientX,y:e.clientY};
});
document.addEventListener('pointerup',e=>{
 photoPointers.delete(e.pointerId);
 const swipe=photoSwipe;
 if(swipe?.id!==e.pointerId)return;
 resetPhotoSwipe();
 const dx=e.clientX-swipe.x,dy=e.clientY-swipe.y;
 const threshold=Math.max(48,Math.min(96,swipe.width*.16));
 if(swipe.horizontal&&canSwipePhoto()&&Math.abs(dx)>=threshold&&Math.abs(dx)>=Math.abs(dy)*1.25){
  if(movePhotoViewer(dx<0?1:-1))return;
 }
 if(swipe.offset&&!reduced()){
  photoSwipeReturn=fullPhoto.animate?.([{translate:swipe.offset+'px'},{translate:'0px'}],{duration:145,easing:'ease-out'});
 }
});
document.addEventListener('pointercancel',e=>{
 if(!photoPointers.delete(e.pointerId))return;
 lastPhotoTap=null;
 if(photoSwipe?.id===e.pointerId)resetPhotoSwipe();
});
const previewPhoto=showPhoto;
let photoViewerWidth=0;
let photoPickerState={query:'',kind:'all',page:0};
let resumeCollectionSearch=null;
showPhoto=function(photos,index){
 if(!Array.isArray(photos)||!photos.length||!Number.isInteger(index)||index<0||index>=photos.length)return;
 photoViewerFocus=document.activeElement;
 photoPickerState={query:'',kind:'all',page:0};
 resumeCollectionSearch=null;
 previewPhoto(photos,index);
 photoViewerWidth=photoViewport.clientWidth;
 $('reader').inert=true;
};
// System photos use a higher-resolution, bounded native decode only inside the full-screen viewer.
function fullResolutionPhotoSource(photo){
 const src=photo?.src;
 if(hasOriginal(photo))return localPoster(photo.originalId)+'?size=full';
 if(isVideo(photo)||typeof src!=='string')return src;
 return /^https:\/\/flipyear\.local\/media\/[0-9]+\?v=[0-9]+$/.test(src)?src+'&size=full':src;
}
const updatePhoto=updatePhotoViewer;
updatePhotoViewer=function(){
 resetPhotoSwipe();destroyPhotoZoom();lastPhotoTap=null;photoPointers.clear();
 updatePhoto();
 const photo=photoSet[photoAt],video=isVideo(photo);
 const previewSource=photo.src,detailedSource=fullResolutionPhotoSource(photo);
 const unavailable=()=>{
  finishPhotoLoading();
  showToast(video?'视频封面不可用，仍可尝试播放。':'照片不可用，请检查授权后重新扫描。',true);
 };
 finishPhotoLoading();
 photoViewport.classList.add('photo-loading');
 photoLoadStatus.textContent=video?'正在加载视频封面…':'正在加载照片…';
 photoLoadTimer=setTimeout(()=>{photoLoadStatus.hidden=false;},180);
 fullPhoto.onerror=detailedSource===previewSource?unavailable:()=>{
  fullPhoto.onerror=unavailable;
  requestPhotoSource(previewSource);
 };
 fullPhoto.setAttribute('aria-label',video?'视频封面，可双击缩放':'照片，可双击缩放');
 requestPhotoSource(detailedSource);
};
const closePhoto=closePhotoViewer;
closePhotoViewer=function(){
 if(!$('dialogLayer').hidden&&$('photoPicker'))closeDialog();
 const resume=resumeCollectionSearch;
 resumeCollectionSearch=null;
 finishPhotoLoading();resetPhotoSwipe();destroyPhotoZoom();lastPhotoTap=null;photoPointers.clear();closePhoto();lock();
 $('reader').inert=!$('dialogLayer').hidden;
 if(photoViewerFocus?.isConnected&&!photoViewerFocus.closest('[inert]'))photoViewerFocus.focus();
 else if(!$('reader').hidden)$('closeReader').focus();
 if(resume&&$('dialogLayer').hidden)resume(photoSet[photoAt]);
};
$('closePhotoViewer').onclick=closePhotoViewer;
window.addEventListener('resize',()=>{
 if($('photoViewer').hidden)return;
 resetPhotoSwipe();
 const width=photoViewport.clientWidth;
 // Opening the software keyboard can change only the height.
 if(width!==photoViewerWidth)resetPhotoZoom();
 photoViewerWidth=width;
});
const openPhotoPickerButton=$('openPhotoPicker');
const closeBeforePicker=closeDialog;
closeDialog=function(){
 const picker=$('photoPicker');
 listedPhotos=null;
 closeBeforePicker();
 picker?.remove();
};
$('closeDialog').onclick=closeDialog;
function normalizePhotoSearch(text){
 return text.normalize('NFKC').toLowerCase()
  .replace(/(\d{4})\s*[-./年]\s*(\d{1,2})(?:\s*[-./月]\s*(\d{1,2})(?:\s*日)?|\s*月)?/g,
   (_,year,month,day)=>year+'-'+month.padStart(2,'0')+(day?'-'+day.padStart(2,'0'):''))
  .replace(/(\d{1,2})\s*月\s*(\d{1,2})(?:\s*日)?/g,(_,month,day)=>Number(month)+'月'+Number(day)+'日');
}
function openPhotoPicker(){
 if($('photoViewer').hidden||photoSet.length<2||!$('dialogLayer').hidden)return;
 openPhotoPickerButton.focus({preventScroll:true});
 browsePhotoPicker('浏览缩略图',photoSet,photoPickerState,photoAt,index=>selectPhotoViewer(index));
}
const deviceSearchText=new WeakMap();
function searchablePhotoText(photo){
 const device=/^device-/.test(photo.id||'');
 if(device&&deviceSearchText.has(photo))return deviceSearchText.get(photo);
 const date=typeof photo.date==='string'?photo.date:'';
 const day=validPhotoDate(date)?Number(date.slice(5,7))+'月'+Number(date.slice(8))+'日':'';
 const text=normalizePhotoSearch([photo.filename,photo.caption,photo.bucket,photo.bookTitle,date,date.replaceAll('-',''),day].filter(Boolean).join(' '));
 if(device)deviceSearchText.set(photo,text);
 return text;
}
function browsePhotoPicker(title,photos,filters,activeIndex,onSelect){
 // Keep the keyboard closed until the user touches the search field.
 openDialog(title,'<div id="photoPicker"></div>');
 $('photoPicker').innerHTML=`
  <div class="photo-picker-tools">
   <div class="photo-picker-searchbox">
    <input type="search" id="photoPickerSearch" aria-label="按日期、文件名、相册名或备注查找" placeholder="搜索日期、文件名、相册名或备注" autocomplete="off" enterkeyhint="search">
    <button type="button" class="icon" id="photoPickerClear" aria-label="清除搜索" title="清除搜索" hidden>${icon('close')}</button>
   </div>
   <div class="photo-picker-filters">
    <div class="photo-picker-types" role="group" aria-label="影像类型">
     <button type="button" data-kind="all" aria-pressed="true">全部</button>
     <button type="button" data-kind="photo" aria-pressed="false">照片</button>
     <button type="button" data-kind="video" aria-pressed="false">视频</button>
    </div>
    <span id="photoPickerResults" class="photo-picker-results" role="status"></span>
   </div>
  </div>
  <div class="photo-picker-pages" id="photoPickerPages" hidden>
   <button type="button" class="icon" id="photoPickerPrev" aria-label="上一组缩略图">${icon('left')}</button>
   <select id="photoPickerRange" aria-label="选择缩略图范围"></select>
   <button type="button" class="icon" id="photoPickerNext" aria-label="下一组缩略图">${icon('right')}</button>
  </div>
  <div class="photo-picker-grid" id="photoPickerGrid" role="group" aria-label="照片和视频"></div>
  <p class="photo-picker-empty" id="photoPickerEmpty" hidden>没有符合条件的影像</p>`;
 const search=$('photoPickerSearch'),clear=$('photoPickerClear');
 const management=window.installCollectionActions?.(filters,photos,$('photoPicker'));
 let sourceFilter;
 if(filters.source!==undefined){
  $('photoPickerFiltersSource')?.remove();
  sourceFilter=el('select','photo-picker-source');
  sourceFilter.id='photoPickerFiltersSource';
  sourceFilter.setAttribute('aria-label','影像来源');
  for(const [value,label] of [['all','全部来源'],['device','系统相册'],['daily','每日照片'],['book','自建相册']]){
   const option=el('option',null,label);option.value=value;sourceFilter.append(option);
  }
  sourceFilter.value=filters.source;
  $('photoPicker').querySelector('.photo-picker-filters').after(sourceFilter);
  sourceFilter.onchange=()=>{filters.source=sourceFilter.value;applyFilters();};
 }
 const typeButtons=[...$('photoPicker').querySelectorAll('[data-kind]')];
 const grid=$('photoPickerGrid'),range=$('photoPickerRange');
 const prev=$('photoPickerPrev'),next=$('photoPickerNext');
 const pageSize=48,media=filters.media||photos.map((photo,index)=>({
  photo,index,kind:isVideo(photo)?'video':'photo',source:photo.searchSource||(/^device-/.test(photo.id||'')?'device':''),
  searchText:searchablePhotoText(photo)
 }));
 if(filters.source!==undefined)filters.media=media;
 let matches=[];
 search.value=filters.query;
 function renderPage(page){
  const first=page*pageSize;
  const cards=document.createDocumentFragment(),visible=matches.slice(first,first+pageSize);
  for(const {photo,index,kind} of visible){
   const button=el('button','photo-picker-card');
   button.type='button';
   button.dataset.photoIndex=index;
   button.setAttribute('aria-label',`第 ${index+1} 项，${kind==='video'?'视频':'照片'}，${photo.caption||photo.filename||dateText(photo.date)}`);
   if(index===activeIndex)button.setAttribute('aria-current','true');
   const thumbnail=el('img');
   thumbnail.loading='lazy';
   thumbnail.decoding='async';
   thumbnail.alt='';
   thumbnail.onerror=()=>{thumbnail.hidden=true;};
   thumbnail.src=mediaThumbnail(photo);
   button.append(thumbnail,el('span','photo-picker-index',String(index+1)));
   if(kind==='video')button.append(el('span','photo-picker-kind','视频'));
   button.onclick=()=>{
    if(management?.select(index))return;
    closeDialog();
    onSelect(index,matches);
   };
   cards.append(button);
  }
  grid.replaceChildren(cards);
  management?.refresh(visible.map(item=>item.index));
  grid.scrollTop=0;
  filters.page=page;
  range.value=page;
  const focused=document.activeElement;
  prev.disabled=page===0;
  next.disabled=page>=range.options.length-1;
  if((focused===prev||focused===next)&&focused.disabled)range.focus();
 }
 function applyFilters(reopening=false){
  const terms=normalizePhotoSearch(filters.query).trim().split(/\s+/).filter(Boolean);
  matches=media.filter(item=>(filters.kind==='all'||filters.kind===item.kind)&&(filters.source===undefined||filters.source==='all'||filters.source===item.source)&&terms.every(term=>item.searchText.includes(term)));
  for(const button of typeButtons)button.setAttribute('aria-pressed',String(button.dataset.kind===filters.kind));
  clear.hidden=!filters.query;
  $('photoPickerResults').textContent=`${matches.length} 项`;
  $('photoPickerEmpty').hidden=matches.length>0;
  grid.hidden=!matches.length;
  const count=Math.ceil(matches.length/pageSize);
  $('photoPickerPages').hidden=count<2;
  const options=document.createDocumentFragment();
  for(let page=0;page<count;page++){
   const first=page*pageSize+1,last=Math.min((page+1)*pageSize,matches.length);
   const option=el('option',null,`${first} 至 ${last}`);
   option.value=page;
   options.append(option);
  }
  range.replaceChildren(options);
  const current=matches.findIndex(item=>item.index===activeIndex);
  const resume=current>=0?Math.floor(current/pageSize):filters.page;
  renderPage(reopening?Math.min(resume,Math.max(0,count-1)):0);
 }
 let searchTimer;
 function updateSearch(immediate=false){
  clearTimeout(searchTimer);
  const update=()=>{if(search.isConnected&&filters.query!==search.value){filters.query=search.value;applyFilters();}};
  if(immediate||media.length<1000)update();
  else searchTimer=setTimeout(update,120);
 }
 search.oninput=event=>{if(!event.isComposing)updateSearch();};
 search.oncompositionend=()=>updateSearch();
 search.onkeydown=event=>{
  if(event.key==='Enter'&&!event.isComposing){
   event.preventDefault();
   updateSearch(true);
   (grid.querySelector('button')||$('closeDialog')).focus();
  }
 };
 clear.onclick=()=>{search.value='';updateSearch(true);search.focus();};
 for(const button of typeButtons)button.onclick=()=>{
  if(filters.kind===button.dataset.kind)return;
  filters.kind=button.dataset.kind;
  applyFilters();
 };
 range.onchange=()=>renderPage(Number(range.value));
 prev.onclick=()=>renderPage(Number(range.value)-1);
 next.onclick=()=>renderPage(Number(range.value)+1);
 applyFilters(true);
 const selected=grid.querySelector('[aria-current="true"]');
 selected?.focus({preventScroll:true});
 selected?.scrollIntoView({block:'nearest',inline:'nearest'});
}
openPhotoPickerButton.onclick=openPhotoPicker;
const collectionSearchButton=el('button','secondary collection-search','搜索照片和视频');
collectionSearchButton.type='button';
collectionSearchButton.id='collectionSearch';
collectionSearchButton.setAttribute('aria-haspopup','dialog');
collectionSearchButton.insertAdjacentHTML('afterbegin',icon('grid'));
$('yearsPanel').querySelector('.year-intro').append(collectionSearchButton);
const globalSearch=el('button','icon');
globalSearch.id='globalSearch';globalSearch.type='button';
globalSearch.setAttribute('aria-label','全局搜索照片和视频');
globalSearch.innerHTML='<svg aria-hidden="true" viewBox="0 0 24 24"><circle cx="10.8" cy="10.8" r="6.4"/><path d="m16 16 4 4"/></svg>';
$('backupBtn').before(globalSearch);
function openCollectionSearch(trigger,previous={}){
 if(!state||!$('dialogLayer').hidden)return;
 const photos=searchCollectionRecords();
 const filters={query:previous.query||'',kind:previous.kind||'all',page:previous.page||0,source:previous.source||'all',management:'all',trigger,selection:previous.selection};
 function openSearch(activePhoto){
  trigger.focus({preventScroll:true});
  browsePhotoPicker('搜索相册',photos,filters,photos.indexOf(activePhoto),(index,matches)=>{
   showPhoto(matches.map(item=>item.photo),matches.findIndex(item=>item.index===index));
   resumeCollectionSearch=openSearch;
  });
  $('photoPicker').dataset.collectionSearch='true';
  if(!activePhoto&&photos.length&&!previous.management)$('photoPickerSearch').focus({preventScroll:true});
  if(!photos.length)$('photoPickerEmpty').textContent='添加照片或连接手机相册后即可搜索';
 }
 openSearch();
}
collectionSearchButton.onclick=()=>openCollectionSearch(collectionSearchButton);
globalSearch.onclick=()=>openCollectionSearch(globalSearch);
window.closeCollectionSearch=()=>{
 resumeCollectionSearch=null;
 if(!$('dialogLayer').hidden&&$('photoPicker')?.dataset.collectionSearch)closeDialog();
};
// All photo entry points use the same viewer, including photos without a date.
const previewPageNode=pageNode;
pageNode=function(p,index){
 const node=previewPageNode(p,index),image=node.querySelector('.page-image');
 image.dataset.photoIndex=index;image.tabIndex=0;image.setAttribute('role','button');
 image.setAttribute('aria-label','放大查看'+(p.caption||'第'+(index+1)+'张照片'));
 return node;
};
bindPhotoTap($('reader'),'.page-image[data-photo-index]',target=>{
 const book=current(),index=Number(target.dataset.photoIndex);
 if(!book||!book.pages[index])return;
 customEngine?.cancelTurn();showPhoto(book.pages,index);
});
bindPhotoTap($('yearBookFrame'),'[data-action="day"]',target=>{
 if(!yearEngine)return;
 yearEngine.cancelTurn();openJournalDay(target.dataset.date);
});
const timelinePhotos=renderTimeline;
renderTimeline=function(){
 timelinePhotos();
 const groups=new Map();
 for(const b of state.books)for(const p of b.pages){const key=p.date||'未标注';if(!groups.has(key))groups.set(key,[]);groups.get(key).push(p);}
 const sorted=[...groups].sort(([a],[b])=>b.localeCompare(a));
 for(const [i,row]of [...$('timeline').children].entries()){
  const photos=sorted[i]?.[1];if(!photos)continue;
  for(const [j,button]of [...row.querySelectorAll('.memory-photos button')].entries())button.onclick=()=>showPhoto(photos,j);
 }
};
// Keep keyboard focus and arrows inside the viewer; the underlying book stays still.
$('photoViewer').addEventListener('keydown',e=>{
 if(e.key==='Tab'){
  const items=[...$('photoViewer').querySelectorAll('button')].filter(b=>!b.disabled&&!b.hidden&&b.getClientRects().length);
  const first=items[0],last=items.at(-1);
  if(e.shiftKey&&document.activeElement===first){e.preventDefault();last.focus();}
  else if(!e.shiftKey&&document.activeElement===last){e.preventDefault();first.focus();}
 }
 if(e.key==='+'||e.key==='='){e.preventDefault();$('photoZoomIn').click();}
 if(e.key==='-'){e.preventDefault();$('photoZoomOut').click();}
 if(e.key==='0'){e.preventDefault();resetPhotoZoom();}
});

const originalEngineInfo=$('engineInfo').onclick;
$('engineInfo').onclick=()=>{originalEngineInfo();const details=el('details'),summary=el('summary',null,'大图缩放：Panzoom 4.6.2 · MIT'),license=el('pre','viewer-license',"Copyright 2016-2019 Timmy Willison\n\nPermission is hereby granted, free of charge, to any person obtaining\na copy of this software and associated documentation files (the\n\"Software\"), to deal in the Software without restriction, including\nwithout limitation the rights to use, copy, modify, merge, publish,\ndistribute, sublicense, and/or sell copies of the Software, and to\npermit persons to whom the Software is furnished to do so, subject to\nthe following conditions:\n\nThe above copyright notice and this permission notice shall be\nincluded in all copies or substantial portions of the Software.\n\nTHE SOFTWARE IS PROVIDED \"AS IS\", WITHOUT WARRANTY OF ANY KIND,\nEXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF\nMERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND\nNONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE\nLIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION\nOF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION\nWITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.\n");details.append(summary,license);$('dialogBody').append(details);};
