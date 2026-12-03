const {chromium}=require('playwright');
const assert=require('node:assert/strict');
const path=require('node:path');
(async()=>{
 const browser=await chromium.launch({executablePath:process.env.CHROME_BIN||undefined,args:['--no-sandbox']});
 try{
  const context=await browser.newContext({viewport:{width:390,height:844},hasTouch:true});
  await context.addInitScript(()=>{
   window.calls={};
   window.Android={clearPreviewCache:()=>{calls.cache=(calls.cache||0)+1;onPreviewCacheCleared(1048576,0);}};
   window.AlbumMedia={saveEncryptedArchive:(json,password)=>{calls.encrypted={json:JSON.parse(json),password};onAlbumArchiveSaved(true);},
    restoreEncryptedArchive:password=>{calls.restore=password;onAlbumMediaError('test');}};
   window.PhotoBook={save:json=>{calls.pdf=JSON.parse(json);onAlbumPdfResult(true,'照片书 PDF 已保存');}};
  });
  const page=await context.newPage(),errors=[];
  page.on('pageerror',error=>errors.push(error.message));
  await page.goto('file://'+path.resolve(__dirname,'../FlipYear.html'));
  await page.waitForSelector('.year-option');
  await page.evaluate(async()=>{
   const photo={id:'trail-a',kind:'photo',src:DEMO_PHOTOS[0],date:'2026-11-10',filename:'Hill.jpg',caption:'入秋',layout:'classic'};
   state.books.push({id:'trail',title:'郊游记录',color:COLORS[0],demo:false,pages:[photo]});
   state.dailyPhotos=[{...photo,id:'trail-b',filename:'Trip.jpg'}];
   state.gallery=Array.from({length:12000},(_,i)=>({id:'device-'+(i+1),date:'2026-11-10',dateSource:'taken',bucket:'相机照片',filename:'IMG_'+i+'.jpg',src:VIDEO_PLACEHOLDER}));
   state.galleryAccess='full';await save(true);renderShelf();
  });
  await page.locator('[data-tab="albums"]').click();
  await page.locator('#globalSearch').click();
  await page.waitForFunction(()=>document.querySelector('#photoPickerResults').textContent==='12002 项');
  assert.equal(await page.locator('.photo-picker-card').count(),48);
  await page.locator('#photoPickerFiltersSource').selectOption('book');
  await page.locator('#photoPickerSearch').fill('郊游记录');
  await page.waitForFunction(()=>document.querySelector('#photoPickerResults').textContent==='1 项');
  await page.getByRole('button',{name:'批量选择',exact:true}).click();
  await page.locator('.photo-picker-card').click();
  await page.getByRole('button',{name:'导出 PDF',exact:true}).click();
  assert.equal(await page.evaluate(()=>calls.pdf.photos.length),1);
  await page.getByRole('button',{name:'收藏',exact:true}).click();
  assert.equal(await page.evaluate(()=>state.books.find(b=>b.id==='trail').pages[0].favorite),true);
  await page.getByRole('button',{name:'批量选择',exact:true}).click();
  await page.locator('.photo-picker-card').click();
  await page.getByRole('button',{name:'移到回收站',exact:true}).click();
  await page.locator('#confirmPhotoRecycle').click();
  await page.waitForFunction(()=>state.photoTrash?.length===1);
  await page.getByRole('button',{name:'回收站',exact:true}).click();
  await page.getByRole('button',{name:'批量选择',exact:true}).click();
  await page.locator('.photo-picker-card').click();
  await page.getByRole('button',{name:'恢复',exact:true}).click();
  await page.waitForFunction(()=>state.photoTrash.length===0&&state.books.find(b=>b.id==='trail').pages.length===1);
  await page.waitForFunction(()=>document.querySelector('#toast').textContent==='已恢复 1 项');
  await page.locator('#closeDialog').click();
  await page.locator('[data-tab="settings"]').click();
  await page.locator('#clearPreviewCache').click();
  await page.locator('#confirmPreviewCleanup').click();
  assert.equal(await page.evaluate(()=>calls.cache),1);
  await page.locator('#exportEncrypted').click();
  await page.locator('#archivePassword').fill('strongly-protected-852');
  await page.locator('#archivePasswordAgain').fill('strongly-protected-852');
  await page.locator('#archivePasswordForm button[type=submit]').click();
  const backup=await page.evaluate(()=>calls.encrypted);
  assert.equal(backup.json.version,3);
  assert.equal(backup.json.books.length,2);
  assert.equal(backup.json.books[0].pages[0].favorite,true);
  await page.reload();
  await page.waitForFunction(()=>state?.gallery?.length===12000);
  const dbShape=await page.evaluate(()=>new Promise((resolve,reject)=>{
   const tx=db.transaction('state'),store=tx.objectStore('state'),main=store.get('main'),gallery=store.get('gallery');
   tx.oncomplete=()=>resolve({hasEmbedded:Object.hasOwn(main.result,'gallery'),count:gallery.result.length});
   tx.onerror=reject;
  }));
  assert.deepEqual(dbShape,{hasEmbedded:false,count:12000});
  assert.deepEqual(errors,[]);
  console.log('PASS 12,000-photo paged index, source search, PDF selection, favorites, round-trip recycle, cache bridge, encrypted backup bridge and split database.');
 }finally{await browser.close();}
})().catch(error=>{console.error(error);process.exitCode=1;});
