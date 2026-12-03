/* Photo management operates on FlipYear records. Android system originals stay in MediaStore. */
'use strict';
function photoLocation(photo){
 if(!photo||photo.searchSource==='device'||!photo.bookId&&/^device-(?:video-)?[1-9][0-9]*$/.test(photo.id||''))return null;
 if(photo.bookId)return state.books.find(book=>!book.demo&&book.id===photo.bookId);
 if((state.dailyPhotos||[]).some(item=>item.id===photo.id))return journalMediaBook('daily');
 return state.books.find(book=>!book.demo&&book.pages.includes(photo));
}
function canFavorite(photo){return !!photoLocation(photo)||/^device-(?:video-)?[1-9][0-9]*$/.test(photo?.id||'');}
function isFavorite(photo){
 if(!photo)return false;
 const book=photoLocation(photo);
 return book?book.pages.find(item=>item.id===photo.id)?.favorite===true:state.deviceFavorites?.[photo.id]===true;
}
async function setFavorites(photos,value){
 const updates=new Map(),previousDevice=state.deviceFavorites;
 const device={...previousDevice};
 for(const photo of photos){
  const book=photoLocation(photo),page=book?.pages.find(item=>item.id===photo.id);
  if(page){updates.set(page,page.favorite);page.favorite=value;}
  else if(canFavorite(photo)){
   if(value)device[photo.id]=true;else delete device[photo.id];
  }
 }
 if(!updates.size&&!photos.some(canFavorite))return false;
 state.deviceFavorites=device;
 if(await save())return true;
 state.deviceFavorites=previousDevice;
 for(const [page,old] of updates){if(old===undefined)delete page.favorite;else page.favorite=old;}
 return false;
}
function trashEntries(){return state.photoTrash||[];}
function canRecycle(photo){return !!photoLocation(photo);}
function redrawManagedPhotos(){
 renderShelf();
 if(tab==='memories'){renderTimeline();renderToday();}
 if(!$('reader').hidden&&current()){
  pageIndex=Math.min(pageIndex,Math.max(0,current().pages.length-1));renderReader();
 }
 if(!$('yearReader').hidden){
  yearPhotos=recordCatalog().photos.filter(p=>p.date.startsWith(String(selectedYear)));
  ({byDate:yearPhotosByDate,monthTotals:yearMonthTotals}=indexYearPhotos(yearPhotos));
  mountYearEngine();
 }
}
async function movePhotosToTrash(photos){
 const groups=new Map(),entries=[];
 for(const photo of photos){
  const book=photoLocation(photo);
  if(!book)continue;
  const index=book.pages.findIndex(item=>item.id===photo.id);
  if(index<0)continue;
  const page=book.pages[index];
  if(!groups.has(book.pages))groups.set(book.pages,new Set());
  if(groups.get(book.pages).has(page))continue;
  groups.get(book.pages).add(page);
  entries.push({key:uid(),photo:page,bookId:book.id,bookTitle:book.title||'',index,removedAt:Date.now(),
   previousId:book.pages[index-1]?.id,nextId:book.pages[index+1]?.id});
 }
 if(!entries.length)return 0;
 const previous=state.photoTrash;
 const snapshots=new Map();
 for(const [pages,remove] of groups){
  snapshots.set(pages,pages.slice());
  const kept=pages.filter(page=>!remove.has(page));pages.splice(0,pages.length,...kept);
 }
 state.photoTrash=[...entries,...trashEntries()];
 if(await save()){redrawManagedPhotos();return entries.length;}
 state.photoTrash=previous;
 for(const [pages,snapshot] of snapshots)pages.splice(0,pages.length,...snapshot);
 return 0;
}
async function restoreTrash(photos){
 const keys=new Set(photos.map(photo=>photo.trashKey)),previous=trashEntries(),previousBooks=state.books.slice(),snapshots=new Map();
 const restore=previous.filter(item=>keys.has(item.key)).sort((a,b)=>a.index-b.index);
 const recovered=new Map();
 state.dailyPhotos=state.dailyPhotos||[];
 for(const item of restore){
  let book=journalMediaBook(item.bookId);
  if(!book){
   book=recovered.get(item.bookId);
   if(!book){
    const now=Date.now();
    book={id:uid(),title:(item.bookTitle||'恢复的照片').slice(0,36),subtitle:'',color:COLORS[0],created:now,updated:now,demo:false,pages:[]};
    state.books.push(book);recovered.set(item.bookId,book);
   }
  }
  if(!snapshots.has(book.pages))snapshots.set(book.pages,book.pages.slice());
  const next=book.pages.findIndex(page=>page.id===item.nextId),before=book.pages.findIndex(page=>page.id===item.previousId);
  const insertion=next>=0?next:before>=0?before+1:Math.min(item.index,book.pages.length);
  book.pages.splice(insertion,0,item.photo);
 }
 state.photoTrash=previous.filter(item=>!keys.has(item.key)).map(item=>{
  const recoveredBook=recovered.get(item.bookId);
  return recoveredBook?{...item,bookId:recoveredBook.id}:item;
 });
 if(await save()){redrawManagedPhotos();return restore.length;}
 state.photoTrash=previous;state.books=previousBooks;
 for(const [pages,snapshot] of snapshots)pages.splice(0,pages.length,...snapshot);
 return 0;
}
async function removeFromTrash(photos){
 const previous=trashEntries(),keys=new Set(photos.map(photo=>photo.trashKey));
 state.photoTrash=previous.filter(item=>!keys.has(item.key));
 if(await save())return previous.length-state.photoTrash.length;
 state.photoTrash=previous;return 0;
}
const galleryViewerUpdate=updatePhotoViewer;
updatePhotoViewer=function(){
 galleryViewerUpdate();
 const photo=photoSet[photoAt],button=$('toggleFavorite');
 button.hidden=photo.trashKey||!canFavorite(photo);
 button.textContent=isFavorite(photo)?'取消收藏':'收藏';
 button.setAttribute('aria-pressed',String(isFavorite(photo)));
};
$('originalActions').append(el('button','secondary','收藏'));
const favoriteToggle=$('originalActions').lastElementChild;
favoriteToggle.id='toggleFavorite';
favoriteToggle.type='button';
favoriteToggle.onclick=async()=>{
 const photo=photoSet[photoAt],wanted=!isFavorite(photo);
 favoriteToggle.disabled=true;
 try{
  if(await setFavorites([photo],wanted)){
   favoriteToggle.textContent=wanted?'取消收藏':'收藏';
   favoriteToggle.setAttribute('aria-pressed',String(wanted));
   showToast(wanted?'已收藏':'已取消收藏');
  }
 }finally{favoriteToggle.disabled=false;}
};

function searchCollectionRecords(){
 const photos=(state.dailyPhotos||[]).map(photo=>({...photo,searchSource:'daily'}));
 for(const photo of state.gallery||[])photos.push(photo);
 for(const book of state.books){
  if(book.demo)continue;
  for(const photo of book.pages)photos.push({...photo,bookId:book.id,bookTitle:book.title,searchSource:'book'});
 }
 return photos.sort((a,b)=>{const left=a.date||'',right=b.date||'';return left===right?0:left<right?1:-1;});
}
function openManagedPhotos(mode,trigger,previous={}){
 const trash=mode==='trash';
 const photos=trash?trashEntries().map(item=>({...item.photo,trashKey:item.key})):
  searchCollectionRecords().filter(isFavorite);
 const title=trash?'回收站':'收藏';
 const filters={query:previous.query||'',kind:previous.kind||'all',page:previous.page||0,management:mode,trigger,selection:previous.selection};
 browsePhotoPicker(title,photos,filters,-1,(index,matches)=>{
  showPhoto(matches.map(item=>item.photo),matches.findIndex(item=>item.index===index));
  resumeCollectionSearch=()=>openManagedPhotos(mode,trigger,filters);
 });
 $('photoPicker').dataset.collectionSearch='true';
 if(!photos.length)$('photoPickerEmpty').textContent=trash?'回收站为空':'还没有收藏的照片或视频';
}
let cancelRecycleConfirmation=null;
const closeBeforeRecycle=closeDialog;
closeDialog=function(){
 const cancel=cancelRecycleConfirmation;
 cancelRecycleConfirmation=null;
 closeBeforeRecycle();
 cancel?.();
};
$('closeDialog').onclick=closeDialog;
function installCollectionActions(filters,photos,picker){
 if(!filters.management)return null;
 const scope=filters.management,trash=scope==='trash';
 const toolbar=el('div','photo-management');
 const toggle=el('button','secondary','批量选择'),status=el('span','photo-picker-results');
 status.setAttribute('role','status');
 const actions=el('div','photo-management-actions');
 const sheet=el('button','secondary','选中本页'),clear=el('button','secondary','清除选择');
 const first=el('button','secondary',trash?'恢复':scope==='favorites'?'取消收藏':'收藏'),
  second=el('button','secondary',trash?'移出回收站':'移到回收站');
 toolbar.append(toggle,status,actions);actions.append(sheet,clear,first,second);
 picker.querySelector('.photo-picker-tools').after(toolbar);
 const selectionKey=photo=>JSON.stringify([photo.trashKey||'',photo.bookId||'',photo.searchSource||'',photo.id]);
 const savedSelection=filters.selection;
 filters.selection=undefined;
 const selected=new Set();
 if(savedSelection)for(const [index,photo] of photos.entries())if(savedSelection.has(selectionKey(photo)))selected.add(index);
 const pdf=!trash&&globalThis.PhotoBook?.save?el('button','secondary','导出 PDF'):null;
 if(pdf){actions.append(pdf);pdf.onclick=()=>exportPhotoBook('我的照片书',items());}
 toggle.hidden=!photos.length;
 let enabled=selected.size>0,saving=false,visible=[];
 function refresh(indices=visible){
  visible=indices;
  const list=items(),recyclable=trash?list.length:list.filter(canRecycle).length;
  status.textContent=enabled?`已选 ${selected.size} 项`:'';
  toggle.textContent=enabled?'退出选择':'批量选择';
  actions.hidden=!enabled;
  toggle.disabled=saving;
  sheet.disabled=saving||!visible.length||visible.every(index=>selected.has(index));
  clear.disabled=saving||!selected.size;
  if(pdf)pdf.disabled=saving||!list.some(photo=>!isVideo(photo));
  first.disabled=saving||!list.length;
  second.disabled=saving||!recyclable;
  second.title=!trash&&list.length&&recyclable!==list.length?'回收对象为自建相册和每日照片中的项目':'';
  for(const card of picker.querySelectorAll('.photo-picker-card')){
   if(enabled)card.setAttribute('aria-pressed',String(selected.has(Number(card.dataset.photoIndex))));
   else card.removeAttribute('aria-pressed');
  }
 }
 function items(){return [...selected].map(index=>photos[index]);}
 function reopen(selection){
  const previous={...filters,selection};
  if(scope==='all')openCollectionSearch(filters.trigger,previous);
  else openManagedPhotos(scope,filters.trigger,previous);
 }
 const stillOpen=()=>!$('dialogLayer').hidden&&$('photoPicker')===picker;
 first.onclick=async()=>{
  const list=items();
  saving=true;refresh();
  try{
   if(trash){
    const count=await restoreTrash(list);
    if(count){if(stillOpen()){closeDialog();reopen();}showToast(`已恢复 ${count} 项`);}
   }else if(await setFavorites(list,scope!=='favorites')){
    showToast(scope==='favorites'?'已取消所选收藏':'已收藏所选项目');
    if(scope==='favorites'){
     if(stillOpen()){closeDialog();reopen();}
    }else{enabled=false;selected.clear();}
   }
  }finally{saving=false;if(stillOpen())refresh();}
 };
 second.onclick=()=>{
  const selectedPhotos=items(),list=trash?selectedPhotos:selectedPhotos.filter(canRecycle);
  if(!list.length)return;
  const selection=new Set(selectedPhotos.map(selectionKey));
  const message=trash?'所选记录会从回收站移除。可在设置中释放应用内未使用的媒体副本。':`将 ${list.length} 项应用内记录移到回收站。手机系统相册中的原件会保留。`;
  closeDialog();
  openDialog(trash?'移出回收站？':'移到回收站？',`<p>${message}</p><div class="dialog-buttons"><button class="secondary" id="cancelPhotoRecycle">取消</button><button class="primary" id="confirmPhotoRecycle">确认处理 ${list.length} 项</button></div>`);
  const confirm=$('confirmPhotoRecycle'),cancel=$('cancelPhotoRecycle');
  cancelRecycleConfirmation=()=>{if($('confirmPhotoRecycle')===confirm)reopen(selection);};
  cancel.onclick=closeDialog;
  confirm.onclick=async()=>{
   cancelRecycleConfirmation=null;
   confirm.disabled=cancel.disabled=true;
   const count=await (trash?removeFromTrash(list):movePhotosToTrash(list));
   if(!$('dialogLayer').hidden&&$('confirmPhotoRecycle')===confirm){closeDialog();reopen();}
   if(count)showToast(trash?`已移除 ${count} 项`:`已放入回收站 ${count} 项`);
  };
 };
 toggle.onclick=()=>{enabled=!enabled;selected.clear();refresh();};
 sheet.onclick=()=>{for(const index of visible)selected.add(index);refresh();};
 clear.onclick=()=>{selected.clear();refresh();};
 if(scope==='all'){
  const favorites=el('button','secondary','收藏夹'),recycle=el('button','secondary','回收站');
  toolbar.prepend(favorites,recycle);
  favorites.onclick=()=>{closeDialog();openManagedPhotos('favorites',filters.trigger);};
  recycle.onclick=()=>{closeDialog();openManagedPhotos('trash',filters.trigger);};
 }
 refresh();
 return {refresh,select(index){
  if(!enabled)return false;
  if(saving)return true;
  if(selected.has(index))selected.delete(index);else selected.add(index);
  refresh();return true;
 }};
}

function exportPhotoBook(title,photos){
 const images=photos.filter(photo=>!isVideo(photo));
 if(!images.length){showToast('请选择要导出的照片',true);return;}
 if(images.length>20){showToast('每份 PDF 最多 20 张照片，请分批选择。',true);return;}
 const docs=images.map(photo=>{
  const id=originalReference(photo);
  return {id:id||'',data:id?'':photo.src,date:photo.date||'',caption:photo.caption||''};
 });
 const json=JSON.stringify({title,photos:docs});
 if(json.length>12*1024*1024){showToast('照片书内容较大，请分批导出。',true);return;}
 busy(true,'正在生成 A4 照片书…');
 try{PhotoBook.save(json);}catch{window.onAlbumPdfResult(false,'无法导出照片书');}
}
window.onAlbumPdfResult=(saved,message)=>{busy(false);showToast(message||'PDF 导出结束',!saved);};
if(globalThis.PhotoBook?.save){
 const pdf=el('button','secondary','导出 PDF 照片书');
 pdf.type='button';pdf.id='exportAlbumPdf';
 $('readerToolsPanel').append(pdf);
 pdf.onclick=()=>{const book=current();if(book)exportPhotoBook(book.title,book.pages);};
}

if(globalThis.Android?.installedVersion&&globalThis.Android?.openUpdatePage){
 const version=el('p','muted','FlipYear v'+Android.installedVersion());
 const update=el('button','secondary','查看已发布的版本');
 update.type='button';update.onclick=()=>Android.openUpdatePage();
 $('engineInfo').before(version,update);
}
