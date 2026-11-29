const {openYearTools,openPhotoTools}=require('./year-tools.cjs');
const {chromium}=require('playwright');
const assert=require('node:assert/strict');
const fs=require('node:fs');const path=require('node:path');
(async()=>{
 const root=path.resolve(__dirname,'..'),browser=await chromium.launch({executablePath:process.env.CHROME_BIN||undefined,args:['--no-sandbox']});
 const context=await browser.newContext({viewport:{width:390,height:844},hasTouch:true,acceptDownloads:true});const p=await context.newPage();const errors=[];p.on('pageerror',e=>errors.push(e.message));
 await p.goto('file://'+root+'/FlipYear.html');await p.waitForSelector('.year-option');await p.evaluate(()=>{state.settings.bookRenderer='curl';state.settings.customRenderer='curl';});assert.equal(await p.locator('.year-option').count(),3);
 const slots=await p.evaluate(()=>({leap:calendarSlots(2024,1).filter(Boolean),nonleap:calendarSlots(2025,1).filter(Boolean),june:calendarSlots(2026,5),valid:validPhotoDate('2024-02-29'),invalid:validPhotoDate('2025-02-29')}));assert.equal(slots.leap.length,29);assert.equal(slots.nonleap.length,28);assert.equal(slots.june[0],1);assert.equal(slots.valid,true);assert.equal(slots.invalid,false);
 await p.locator('#openAnnual').click();await p.waitForFunction(()=>yearEngine?.isReady());assert.equal(await p.evaluate(()=>yearEngine.getPageCount()),14);
 const indexed=await p.evaluate(()=>{
  const photos=Array.from({length:10000},(_,i)=>({id:String(i),date:'2024-06-12',kind:i%7===0?'video':'photo'}));
  const result=indexYearPhotos(photos);
  return {days:result.byDate.size,photos:result.byDate.get('2024-06-12').length,total:result.monthTotals[5],current:yearPhotosByDate.get('2026-06-12')?.length||0};
 });
 assert.deepEqual(indexed,{days:1,photos:10000,total:10000,current:1});
 await openYearTools(p);await p.locator('#yearCoverBack').click();await p.waitForFunction(()=>yearEngine.getCurrentPageIndex()===0);assert.equal(await p.locator('#yearAutoTurn').innerText(),'自动翻页');
 assert.equal(await p.locator('#yearPageLabel').isDisabled(),true);
 await openYearTools(p);await p.locator('#yearAutoTurn').click();
 await p.waitForFunction(()=>yearEngine?.getCurrentPageIndex()>0);
 await openYearTools(p);await p.locator('#yearAutoTurn').click();
 assert.equal(await p.locator('#yearAutoTurn').getAttribute('aria-pressed'),'false');
 await openYearTools(p);await p.locator('#yearAutoTurn').click();await p.keyboard.press('ArrowRight');
 assert.equal(await p.locator('#yearAutoTurn').getAttribute('aria-pressed'),'false');
 await openYearTools(p);await p.locator('#yearCoverBack').click();
 await p.waitForFunction(()=>yearEngine.getCurrentPageIndex()===0);
 await p.locator('#yearNext').click();await p.waitForFunction(()=>yearEngine.getCurrentPageIndex()===1);assert.match(await p.locator('#yearPageLabel').innerText(),/1 月/);
 await p.locator('#yearPrev').click();await p.waitForFunction(()=>yearEngine.getCurrentPageIndex()===0&&!yearEngine.isAnimating());
 await p.locator('#yearMonths [data-month="5"]').click();
 await p.waitForFunction(()=>yearEngine.getCurrentPageIndex()===6&&yearEngine.isReady());
 assert.equal(await p.locator('.calendar-leaf:visible .has-photo[data-action="day"]').count(),6);
 assert.equal(await p.evaluate(()=>{
  const strip=$('yearMonths');
  strip.scrollLeft=0;
  updateYearChrome();
  return strip.scrollLeft;
 }),0,'Refreshing the same month leaves a manually scrolled month strip in place');
 await p.locator('.calendar-leaf:visible [data-date="2026-06-12"]').click();await p.waitForSelector('#photoViewer:not([hidden])');assert.match(await p.locator('#fullPhotoTitle').innerText(),/2026/);assert.equal(await p.locator('#fullPhoto').evaluate(n=>getComputedStyle(n).objectFit),'contain');await p.keyboard.press('Escape');
 await p.locator('#yearPageLabel').click();
 const monthList=p.locator('#dayPhotoList'),monthRows=monthList.locator('button');
 assert.equal(await monthRows.count(),6);
 assert.equal(await monthRows.first().locator('img').getAttribute('loading'),'lazy');
 const scrollTop=await monthList.evaluate(list=>{list.style.maxHeight='216px';list.scrollTop=125;return list.scrollTop;});
 assert.ok(scrollTop>0);
 await monthRows.nth(2).click();
 await p.locator('#openPhotoPicker').click();
 assert.equal(await p.locator('#photoPickerGrid [aria-current="true"]').getAttribute('data-photo-index'),'2');
 await p.locator('#photoPickerGrid [data-photo-index="3"]').click();
 await p.locator('#closePhotoViewer').click();
 assert.equal(await monthList.isVisible(),true);
 assert.equal(await monthList.evaluate(list=>list.scrollTop),scrollTop);
 assert.equal(await monthRows.nth(3).evaluate(row=>document.activeElement===row),true);
 assert.equal(await p.evaluate(()=>yearEngine.getCurrentPageIndex()),6);
 await p.keyboard.press('Escape');
 assert.equal(await monthList.isHidden(),true);
 assert.equal(await p.evaluate(()=>document.activeElement.id),'yearPageLabel');
 await openYearTools(p);await p.locator('#yearCoverPick').click();await p.locator('#coverPicks button').nth(1).click();await p.waitForSelector('#dialogLayer[hidden]',{state:'attached'});const coverId=await p.evaluate(()=>state.yearCovers[2026]);assert.ok(coverId);
 await p.locator('#yearMonths [data-month="7"]').click();await p.locator('#closeYearReader').click();await p.reload();await p.waitForSelector('.year-option');await p.evaluate(()=>{state.settings.bookRenderer='curl';state.settings.customRenderer='curl';});assert.equal(await p.evaluate(()=>state.yearCovers[2026]),coverId);await p.locator('#openAnnual').click();await p.waitForFunction(()=>yearEngine?.isReady());assert.equal(await p.evaluate(()=>yearEngine.getCurrentPageIndex()),8);
 // Real touch events exercise the engine's mobile Pointer Events path in both directions.
 const rect=await p.locator('#yearBookMount').boundingBox(),y=rect.y+rect.height*.48;
 const session=await context.newCDPSession(p);
 async function swipe(x1,x2){await session.send('Input.dispatchTouchEvent',{type:'touchStart',touchPoints:[{x:x1,y}]});for(let i=1;i<=3;i++)await session.send('Input.dispatchTouchEvent',{type:'touchMove',touchPoints:[{x:x1+(x2-x1)*i/3,y}]});await session.send('Input.dispatchTouchEvent',{type:'touchEnd',touchPoints:[]});}
 await swipe(rect.x+rect.width*.85,rect.x+rect.width*.15);await p.waitForFunction(()=>yearEngine.getCurrentPageIndex()===9);await swipe(rect.x+rect.width*.15,rect.x+rect.width*.85);await p.waitForFunction(()=>yearEngine.getCurrentPageIndex()===8);
 await session.send('Input.dispatchTouchEvent',{type:'touchStart',touchPoints:[{x:rect.x+rect.width*.85,y}]});for(let i=1;i<=12;i++){await session.send('Input.dispatchTouchEvent',{type:'touchMove',touchPoints:[{x:rect.x+rect.width*(.85-.7*i/12),y}]});await p.waitForTimeout(40);}await session.send('Input.dispatchTouchEvent',{type:'touchEnd',touchPoints:[]});await p.waitForFunction(()=>yearEngine.getCurrentPageIndex()===9);
 await p.locator('#closeYearReader').click();await p.locator('[data-year="2025"]').click();assert.match(await p.locator('#annualCaptionTitle').innerText(),/2025/);await p.locator('#openAnnual').click();await p.waitForFunction(()=>yearEngine?.isReady());await p.locator('#yearMonths [data-month="1"]').click();assert.equal(await p.locator('.calendar-leaf:visible .has-photo[data-action="day"]').count(),0);await p.locator('#closeYearReader').click();
 for(const viewport of [{width:320,height:740},{width:375,height:812},{width:768,height:1024},{width:844,height:390},{width:1440,height:900}]){await p.setViewportSize(viewport);await p.waitForTimeout(250);assert.equal(await p.evaluate(()=>document.documentElement.scrollWidth<=innerWidth),true,'shelf '+JSON.stringify(viewport));await p.locator('#openAnnual').click();await p.waitForFunction(()=>yearEngine?.isReady());assert.equal(await p.evaluate(()=>document.querySelector('#yearReader').scrollWidth<=innerWidth),true,'reader '+JSON.stringify(viewport));if(viewport.width>=800){await p.locator('#yearMonths [data-month="2"]').click();assert.ok((await p.evaluate(()=>yearEngine.getVisiblePages())).length>=2);}await p.locator('#closeYearReader').click();}
 await p.setViewportSize({width:390,height:844});await p.locator('[data-tab="settings"]').click();await p.locator('#reduceMotion').check();await p.locator('[data-tab="years"]').click();await p.locator('#openAnnual').click();await p.waitForFunction(()=>yearEngine?.isReady());await p.locator('#yearNext').click();assert.equal(await p.evaluate(()=>yearEngine.isAnimating()),false);await p.locator('#closeYearReader').click();await p.locator('[data-tab="settings"]').click();await p.locator('#engineInfo').click();const downloadPromise=p.waitForEvent('download');await p.locator('#exportEngineSource').click();const download=await downloadPromise;assert.match(download.suggestedFilename(),/engine-source/);await p.keyboard.press('Escape');
 await context.close();
 // Mock only the native transport: verify legacy-state migration + partial gallery batch commit at HTTPS origin.
 const native=await browser.newContext({viewport:{width:390,height:844}});const embedded=JSON.parse(fs.readFileSync(path.join(root,'FlipYear.html'),'utf8').match(/const DEMO_PHOTOS=(.*?);\nconst \$=/s)[1]);const img=Buffer.from(embedded[0].split(',')[1],'base64');
 const legacy={version:1,books:[{id:'legacy',title:'旧相册',subtitle:'',color:'#294e40',created:Date.now(),updated:Date.now(),demo:false,pages:[{id:'legacy-photo',src:'data:image/jpeg;base64,'+img.toString('base64'),caption:'保留的照片',date:'2022-06-12',layout:'classic'}]}],settings:{night:false,reduce:false,speed:550},positions:{}};
 await native.addInitScript(legacy=>{window.Android={readLegacyState:()=>JSON.stringify(legacy),clearLegacyState:()=>window.legacyCleared=true,galleryAccess:()=> 'partial'};},legacy);
 await native.route('https://flipyear.local/**',async route=>{const url=new URL(route.request().url());if(url.pathname.startsWith('/media/')){await route.fulfill({body:img,contentType:'image/jpeg'});return;}const file=path.join(root,'app/src/main/assets',url.pathname);try{await route.fulfill({body:fs.readFileSync(file),contentType:file.endsWith('.js')?'application/javascript':file.endsWith('.css')?'text/css':file.endsWith('.json')?'application/json':'text/html'});}catch{await route.fulfill({status:404,body:''});}});
 const n=await native.newPage();n.on('pageerror',e=>errors.push(e.message));await n.goto('https://flipyear.local/index.html');await n.waitForSelector('.year-option');await n.evaluate(()=>{state.settings.bookRenderer='curl';state.settings.customRenderer='curl';});assert.equal(await n.evaluate(()=>state.books[0].title),'旧相册');assert.equal(await n.evaluate(()=>window.legacyCleared),true);assert.equal(await n.locator('.year-option').count(),1);await n.locator('[data-tab="albums"]').click();await n.locator('.album-cover').click();assert.equal(await n.evaluate(()=>customEngine.getPageCount()),1);await n.locator('#closeReader').click();await n.locator('[data-tab="years"]').click();
 await n.evaluate(async()=>{beginGalleryImport();receiveGalleryBatch([{id:'device-1',src:'https://flipyear.local/media/1?v=1',date:'2024-02-29',dateSource:'taken',caption:''},{id:'device-2',src:'https://flipyear.local/media/2?v=2',date:'2023-06-02',dateSource:'added',caption:''}]);await finishGalleryImport('partial',null);});assert.equal(await n.locator('.year-option').count(),3);assert.match(await n.locator('#galleryStatus').innerText(),/部分照片/);assert.match(await n.locator('#galleryStatus').innerText(),/按入库时间/);
 await n.evaluate(async()=>{beginGalleryImport();receiveGalleryBatch([{id:'not-committed'}]);await finishGalleryImport('partial','读取失败');});assert.equal(await n.evaluate(()=>state.gallery.length),2);
 await n.locator('#openAnnual').click();await n.waitForFunction(()=>yearEngine?.isReady());await n.locator('#yearMonths [data-month="1"]').click();await n.locator('.calendar-leaf:visible [data-date="2024-02-29"]').click();await n.waitForSelector('#photoViewer:not([hidden])');assert.match(await n.locator('#fullPhoto').getAttribute('src'),/\/media\/1\?v=1&size=full$/);await n.evaluate(async()=>{window.onGalleryPermissionChanged();});assert.equal(await n.locator('#photoViewer').isHidden(),true);assert.equal(await n.locator('#yearReader').isHidden(),true);await n.waitForFunction(()=>state.gallery.length===0);assert.equal(await n.locator('.year-option').count(),1);assert.equal(await n.evaluate(()=>state.books[0].pages[0].caption),'保留的照片');
 await native.close();await browser.close();assert.deepEqual(errors,[]);console.log('PASS annual wheel, leap-year grids, 12 months, forward/back curl, real touch swipes, portrait/landscape spread, day/full-photo view, cover + position persistence, reduced motion, license/source export, HTTPS legacy migration, gallery partial batches/error rollback/revocation.');
})().catch(e=>{console.error(e);process.exit(1)});
