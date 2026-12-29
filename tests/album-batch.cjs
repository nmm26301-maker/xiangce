const openReaderTools=require('./reader-tools.cjs');
const {chromium}=require('playwright'),assert=require('node:assert/strict'),fs=require('node:fs'),path=require('node:path');
const P='local-photo-11111111-1111-4111-8111-111111111111',Q='local-photo-22222222-2222-4222-8222-222222222222';
const V='local-video-33333333-3333-4333-8333-333333333333',W='local-video-44444444-4444-4444-8444-444444444444';
const poster=id=>'https://flipyear.local/custom-media/'+id+'/poster';
(async()=>{
 const root=path.resolve(__dirname,'..'),browser=await chromium.launch({executablePath:process.env.CHROME_BIN,args:['--no-sandbox']});
 try{
  const demo=JSON.parse(fs.readFileSync(path.join(root,'app/src/main/assets/index.html'),'utf8').match(/const DEMO_PHOTOS=(.*?);\nconst \$=/s)[1]);
  const image=Buffer.from(demo[0].split(',')[1],'base64');const context=await browser.newContext({viewport:{width:390,height:844},hasTouch:true});
  await context.addInitScript(()=>{
   window.nativeResult=null;window.requests={photos:[],pairs:[],exports:[],inspect:[],motion:[],videos:[],archives:[],ack:[],cleanup:[],reports:[]};
   window.Android={playVideo:id=>requests.videos.push(id),saveBackup:(name,json)=>requests.reports.push(JSON.parse(json))};
   window.AlbumMedia={photoImportActive:()=>true,stopPhotoImport:()=>requests.stopped=true,chooseDistinctPhotos:(id,limit,index)=>requests.distinct={id,limit,index:JSON.parse(index)},choosePhotos:(id,limit)=>requests.photos.push({id,limit}),pairVideo:(book,page)=>requests.pairs.push({book,page}),resultUrl:()=>nativeResult?'https://flipyear.local/album-result/'+nativeResult.token:'',finishResult:(token,keep)=>{requests.ack.push({token,keep});nativeResult=null;},saveArchive:json=>requests.archives.push(JSON.parse(json)),cleanup:ids=>{requests.cleanup.push(JSON.parse(ids));onAlbumCleanup(1);}};
   window.PhotoMedia={inspectPhoto:(id,token)=>requests.inspect.push({id,token}),playMotion:id=>requests.motion.push(id),exportOriginal:(id,name,hash,bytes)=>requests.exports.push({id,name,hash,bytes}),deviceReport:()=>JSON.stringify({manufacturer:'mock-device',physicalDeviceTest:'not executed'})};
  });
  await context.route('https://flipyear.local/**',async route=>{
   const url=new URL(route.request().url());if(url.pathname.startsWith('/photo-detail/'))return route.fulfill({status:404,body:''});if(url.pathname.startsWith('/custom-media/'))return route.fulfill({body:image,contentType:'image/jpeg'});
   if(url.pathname.startsWith('/album-result/'))return route.fulfill({body:JSON.stringify(await route.request().frame().evaluate(()=>nativeResult)),contentType:'application/json'});
   const file=path.join(root,'app/src/main/assets',url.pathname);if(!fs.existsSync(file))return route.fulfill({status:404,body:''});await route.fulfill({body:fs.readFileSync(file),contentType:file.endsWith('.js')?'application/javascript':file.endsWith('.css')?'text/css':'text/html'});
  });
  const p=await context.newPage(),errors=[];p.on('pageerror',e=>errors.push(e.message));await p.goto('https://flipyear.local/index.html');await p.waitForSelector('.year-option');await p.evaluate(()=>{state.settings.bookRenderer='curl';state.settings.customRenderer='curl';});
  await p.locator('[data-tab="albums"]').click();await p.locator('#newBook').click();await p.locator('#bookName').fill('原图与实况');await p.locator('#bookForm .primary').click();await p.waitForFunction(()=>current()?.title==='原图与实况'&&!$('reader').hidden);
  const book=await p.evaluate(()=>current().id);await openReaderTools(p);await p.locator('#addPhoto').click();assert.deepEqual(await p.evaluate(()=>requests.photos),[{id:book,limit:1000}]);
  const page={kind:'photo',originalId:P,src:poster(P),originalBytes:12345678,originalSha256:'a'.repeat(64),originalMime:'image/jpeg',width:6000,height:4000,filename:'IMG_20240901.jpg',date:'',caption:'',layout:'classic'};
  await p.evaluate(async result=>{nativeResult=result;await onAlbumMediaResult();},{type:'importPhotos',token:'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa',target:book,pages:[page],created:[P]});
  assert.equal(await p.evaluate(()=>current().pages[0].originalId),P);assert.equal(await p.evaluate(()=>current().pages[0].date),'2024-09-01');
  await p.locator('.photo-leaf:visible .page-image').tap();await p.waitForSelector('#photoViewer:not([hidden])');
  assert.equal(await p.locator('#fullPhoto').getAttribute('src'),poster(P)+'?size=full');assert.equal(await p.locator('#saveOriginal').isVisible(),true);
  assert.equal(await p.locator('#enhanceOriginal').count(),0);
  await p.evaluate(()=>{window.requests.ai=[];window.AiUpscale={openBatch:raw=>window.sent=JSON.parse(raw),open:(id,target,date,name,hash,bytes)=>requests.ai.push({id,target,date,name,hash,bytes})};});
  await p.addScriptTag({content:fs.readFileSync(path.join(root,'app/src/main/assets/ai-upscale.js'),'utf8')});
  assert.equal(await p.locator('#enhanceOriginal').isVisible(),true);
  await p.locator('#enhanceOriginal').click();
  assert.deepEqual(await p.evaluate(()=>requests.ai),[{id:P,target:book,date:'2024-09-01',name:page.filename,hash:page.originalSha256,bytes:page.originalBytes}]);
  assert.equal(await p.evaluate(()=>current().pages.length),1,'AI launching never changes the original');


  await p.locator('#enhanceBatch').click();
  const pack=await p.evaluate(()=>sent);
  assert.equal(pack.entries[0].id,P);assert.equal(pack.entries[0].date,'2024-09-01');assert.equal(pack.books[0].id,book);assert.equal(pack.books[0].room,999);
  const S='local-photo-33333333-3333-4333-8333-333333333333';
  const pages=[Q,S].map((id,i)=>({...page,originalId:id,originalMime:'image/png',src:poster(id),filename:'saved-'+i+'.png',date:'2024-09-01'}));
  const payload={type:'importPhotos',target:book,token:'bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb',pages,created:[Q,S],aiCopies:true,selected:2,processed:2};
  await p.evaluate(async data=>{nativeResult=data;await onAlbumMediaResult();},payload);
  assert.deepEqual(await p.evaluate(()=>current().pages.map(p=>p.originalId)),[P,Q,S]);
  await p.evaluate(async data=>{nativeResult=data;await onAlbumMediaResult();},payload);
  assert.deepEqual(await p.evaluate(()=>current().pages.map(p=>p.originalId)),[P,Q,S]);
  const persisted=await p.evaluate(async()=> (await readDB()).books.find(b=>b.id===current().id).pages.map(q=>q.originalId));
  assert.deepEqual(persisted,[P,Q,S]);
  await p.evaluate(async data=>{window.oldSave=save;save=async()=>false;try{nativeResult=data;await onAlbumMediaResult();}finally{save=window.oldSave;}},{...payload,token:'cccccccc-cccc-4ccc-8ccc-cccccccccccc'});
  assert.equal(await p.evaluate(()=>requests.ack.at(-1).keep),false);assert.deepEqual(await p.evaluate(()=>current().pages.map(p=>p.originalId)),[P,Q,S]);
  assert.deepEqual(errors,[]);
  console.log('PASS batch target / capacity, persisted new copies, no duplicate on redelivery, rollback on failed IndexedDB write');
 }finally{await browser.close()}
})().catch(e=>{console.error(e);process.exit(1)});
