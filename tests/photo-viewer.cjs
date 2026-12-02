const {chromium}=require('playwright');
const assert=require('node:assert/strict');
const path=require('node:path');
(async()=>{
 const root=path.resolve(__dirname,'..');
 const browser=await chromium.launch({executablePath:process.env.CHROME_BIN,args:['--no-sandbox']});
 const context=await browser.newContext({viewport:{width:390,height:844},hasTouch:true});
 const p=await context.newPage(),errors=[];p.on('pageerror',e=>errors.push(e.message));
 await p.goto('file://'+path.join(root,'FlipYear.html'));await p.waitForSelector('.year-option');await p.evaluate(()=>{state.settings.bookRenderer='curl';state.settings.customRenderer='curl';});
 const neighbour=await p.locator('.year-neighbour').getAttribute('data-neighbour-year');await p.locator('.year-neighbour').click();assert.equal(await p.evaluate(()=>selectedYear),Number(neighbour));assert.equal(await p.evaluate(()=>document.querySelector('.year-shelf').scrollTop),0);await p.locator('[data-year="2026"]').click();
 await p.locator('[data-tab="albums"]').click();await p.locator('#continueBook').click();
 await p.waitForFunction(()=>customEngine?.isReady());
 const initial=await p.evaluate(()=>pageIndex);
 await p.locator('.photo-leaf:visible .page-image').tap();
 await p.waitForSelector('#photoViewer:not([hidden])');
 await p.waitForFunction(()=>Math.abs(photoZoom?.getScale()-1)<.01);
 assert.equal(await p.evaluate(()=>$('reader').inert),true);
 assert.equal(await p.evaluate(()=>photoSet[photoAt].src===current().pages[pageIndex].src),true);
 await p.locator('#photoZoomIn').click();await p.waitForFunction(()=>photoZoom.getScale()>1);
 await p.locator('#photoZoomReset').click();await p.waitForFunction(()=>Math.abs(photoZoom.getScale()-1)<.01);
 const cdp=await context.newCDPSession(p),box=await p.locator('#photoViewport').boundingBox();
 const cx=box.x+box.width/2,cy=box.y+box.height/2;
 async function dragPhoto(dx,dy,{cancel=false,followsFinger=false}={}){
  await cdp.send('Input.dispatchTouchEvent',{type:'touchStart',touchPoints:[{id:3,x:cx,y:cy}]});
  for(let step=1;step<=5;step++){
   await cdp.send('Input.dispatchTouchEvent',{type:'touchMove',touchPoints:[{id:3,x:cx+dx*step/5,y:cy+dy*step/5}]});
  }
  if(followsFinger)assert.equal(await p.evaluate(()=>Math.sign(parseFloat(fullPhoto.style.translate))),Math.sign(dx));
  await cdp.send('Input.dispatchTouchEvent',{type:cancel?'touchCancel':'touchEnd',touchPoints:[]});
 }
 await dragPhoto(-110,0,{followsFinger:true});
 assert.equal(await p.evaluate(()=>photoAt),initial+1);
 await p.waitForFunction(()=>photoZoom?.getScale()===1);
 await dragPhoto(110,0,{followsFinger:true});
 assert.equal(await p.evaluate(()=>photoAt),initial);
 await p.waitForFunction(()=>photoZoom?.getScale()===1);
 await dragPhoto(0,115);
 await dragPhoto(-24,0);
 await dragPhoto(-110,0,{cancel:true,followsFinger:true});
 assert.equal(await p.evaluate(()=>photoAt),initial,'Vertical, short and canceled touches never switch photos');
 if(initial===0){
  await dragPhoto(110,0);
  assert.equal(await p.evaluate(()=>photoAt),0,'A swipe at the first photo does not wrap');
 }
 // A genuine two-finger gesture exercises the vendored pointer-based engine.
 const fingers=d=>[{id:1,x:cx-d,y:cy},{id:2,x:cx+d,y:cy}];
 await cdp.send('Input.dispatchTouchEvent',{type:'touchStart',touchPoints:fingers(30)});
 for(let d=40;d<=110;d+=10){await cdp.send('Input.dispatchTouchEvent',{type:'touchMove',touchPoints:fingers(d)});await p.waitForTimeout(20);}
 await cdp.send('Input.dispatchTouchEvent',{type:'touchEnd',touchPoints:[]});
 await p.waitForFunction(()=>photoZoom.getScale()>1.4);
 const scale=await p.evaluate(()=>photoZoom.getScale());assert.ok(scale<=4);
 assert.equal(await p.evaluate(()=>photoAt),initial,'A pinch does not switch photos');
 await p.mouse.move(cx,cy);await p.mouse.down();await p.mouse.move(cx+65,cy+40,{steps:8});await p.mouse.up();
 assert.ok(await p.evaluate(()=>Math.abs(photoZoom.getPan().x)>5));
 const oldPan=await p.evaluate(()=>photoZoom.getPan().x);
 await dragPhoto(-108,0);
 assert.equal(await p.evaluate(()=>photoAt),initial,'A drag while zoomed keeps the current photo');
 assert.ok(await p.evaluate(previous=>Math.abs(photoZoom.getPan().x-previous)>5,oldPan));
 assert.equal(await p.evaluate(()=>pageIndex),initial,'zoom gestures do not turn the book');
 await p.locator('#photoZoomReset').click();await p.waitForFunction(()=>Math.abs(photoZoom.getScale()-1)<.01);
 await p.locator('#fullPhoto').dblclick();await p.waitForFunction(()=>photoZoom.getScale()>2);
 await p.locator('#fullPhoto').dblclick();await p.waitForFunction(()=>Math.abs(photoZoom.getScale()-1)<.01);
 // Two real taps also zoom on touch devices (without compatibility mouse events).
 await p.touchscreen.tap(cx,cy);await p.waitForTimeout(80);await p.touchscreen.tap(cx,cy);
 await p.waitForFunction(()=>photoZoom.getScale()>2);
 await p.keyboard.press('ArrowRight');
 assert.equal(await p.evaluate(()=>photoAt),initial+1);
 assert.equal(await p.evaluate(()=>pageIndex),initial,'viewer arrow does not turn hidden book');
 await p.waitForFunction(()=>Math.abs(photoZoom?.getScale()-1)<.01);
 await p.locator('#closePhotoViewer').click();
 assert.equal(await p.evaluate(()=>$('reader').inert),false);
 assert.equal(await p.evaluate(()=>$('app').inert&&document.body.classList.contains('lock')),true);
 assert.equal(await p.evaluate(()=>pageIndex),initial);
 // Keyboard activation and focus containment.
 await p.locator('.photo-leaf:visible .page-image').focus();await p.keyboard.press('Enter');
 await p.waitForSelector('#photoViewer:not([hidden])');await p.keyboard.press('Shift+Tab');
 assert.equal(await p.evaluate(()=>document.activeElement.id),'fullPhotoNext');
 await p.keyboard.press('Tab');assert.equal(await p.evaluate(()=>document.activeElement.id),'closePhotoViewer');
 await p.keyboard.press('Escape');await p.locator('.photo-leaf:visible .page-image').evaluate(n=>n.click());await p.waitForSelector('#photoViewer:not([hidden])');await p.keyboard.press('Escape');await p.locator('#closeReader').click();
 // Calendar day touch, then return to the same month and its actual neighbours.
 await p.locator('[data-tab="years"]').click();await p.locator('#openAnnual').click();
 await p.waitForFunction(()=>yearEngine?.isReady());await p.locator('#yearMonths [data-month="5"]').click();
 assert.equal(await p.locator('#yearMonthFan .month-preview').count(),4);
 await p.locator('.calendar-leaf:visible [data-date="2026-06-12"]').tap();
 await p.waitForSelector('#photoViewer:not([hidden])');await p.waitForFunction(()=>photoZoom);
 await p.keyboard.press('Escape');assert.equal(await p.evaluate(()=>yearEngine.getCurrentPageIndex()),6);
 assert.equal(await p.evaluate(()=>$('yearReader').inert),false);
 await p.locator('#closeYearReader').click();
 await p.locator('[data-tab="memories"]').click();await p.locator('.memory-photos button').first().click();
 await p.waitForSelector('#photoViewer:not([hidden])');assert.equal(await p.locator('#reader').isHidden(),true);
 for(const viewport of [{width:320,height:740},{width:844,height:390},{width:1440,height:900}]){
  await p.setViewportSize(viewport);await p.waitForTimeout(250);
  assert.equal(await p.evaluate(()=>$('photoViewer').scrollWidth<=innerWidth),true);
  for(const id of ['closePhotoViewer','photoZoomIn','fullPhotoNext']){
   const r=await p.locator('#'+id).boundingBox();assert.ok(r.x>=0&&r.y>=0&&r.x+r.width<=viewport.width&&r.y+r.height<=viewport.height,id+' reachable');
  }
 }
 await p.keyboard.press('Escape');assert.equal(await p.evaluate(()=>document.body.classList.contains('lock')),false);
 await p.setViewportSize({width:390,height:844});
 await p.evaluate(()=>{
  const items=Array.from({length:125},(_,index)=>({
   id:'thumb-'+index,src:DEMO_PHOTOS[index%DEMO_PHOTOS.length],date:index>=115?'2026-12-02':'2026-06-12',
   kind:index===116?'video':'photo',filename:index===116?'Harbor-01.MP4':index===117?'harbor-02.jpg':'',
   caption:index===116?'海边夜景':'',
  }));
  showPhoto(items,52);
 });
 await p.waitForFunction(()=>photoZoom);
 await p.locator('#photoZoomIn').click();
 const scaleBeforePicker=await p.evaluate(()=>photoZoom.getScale());
 const pickerButton=p.locator('#openPhotoPicker'),pickerGrid=p.locator('#photoPickerGrid');
 await pickerButton.click();
 assert.equal(await pickerGrid.locator('button').count(),48);
 assert.equal(await p.locator('#photoPickerRange').inputValue(),'1');
 assert.equal(await pickerGrid.locator('[aria-current="true"]').getAttribute('data-photo-index'),'52');
 assert.equal(await pickerGrid.locator('[aria-current="true"]').evaluate(n=>n===document.activeElement),true);
 assert.equal(await pickerGrid.locator('img').first().getAttribute('loading'),'lazy');
 await p.setViewportSize({width:390,height:445});
 await p.keyboard.press('Escape');
 await p.setViewportSize({width:390,height:844});
 assert.equal(await pickerGrid.count(),0,'Closing the dialog releases its thumbnails');
 assert.equal(await p.evaluate(()=>document.activeElement.id),'openPhotoPicker');
 assert.equal(await p.evaluate(()=>photoZoom.getScale()),scaleBeforePicker);
 await pickerButton.click();await p.locator('#photoPickerNext').click();
 assert.equal(await pickerGrid.locator('button').count(),29);
 assert.equal(await p.locator('#photoPickerNext').isDisabled(),true);
 assert.equal(await p.evaluate(()=>document.activeElement.id),'photoPickerRange');
 assert.match(await pickerGrid.locator('[data-photo-index="116"]').innerText(),/视频/);
 for(const viewport of [{width:320,height:740},{width:844,height:390}]){
  await p.setViewportSize(viewport);
  const dialog=await p.locator('#dialogLayer .dialog').boundingBox();
  assert.ok(dialog.x>=0&&dialog.y>=0&&dialog.x+dialog.width<=viewport.width&&dialog.y+dialog.height<=viewport.height);
 }
 await pickerGrid.locator('[data-photo-index="124"]').click();
 assert.equal(await p.locator('#fullPhotoCount').innerText(),'125 / 125');
 assert.equal(await p.locator('#fullPhotoNext').isDisabled(),true);
 await p.waitForFunction(()=>photoZoom?.getScale()===1);
 await pickerButton.click();await p.locator('#photoPickerRange').selectOption('0');
 await pickerGrid.locator('[data-photo-index="0"]').click();
 assert.equal(await p.locator('#fullPhotoCount').innerText(),'1 / 125');
 await pickerButton.click();
 const search=p.locator('#photoPickerSearch');
 await search.fill('２０２６／１２／２');
 assert.equal(await pickerGrid.locator('button').count(),10);
 assert.equal(await pickerGrid.locator('button').first().getAttribute('data-photo-index'),'115');
 assert.equal(await p.locator('#photoPickerPages').isHidden(),true);
 await p.getByRole('button',{name:'视频',exact:true}).click();
 assert.equal(await pickerGrid.locator('button').count(),1);
 await search.fill('harbor 夜景');
 assert.equal(await pickerGrid.locator('button').first().getAttribute('data-photo-index'),'116');
 await search.fill('没有这种影像');
 assert.equal(await p.locator('#photoPickerEmpty').isVisible(),true);
 assert.equal(await pickerGrid.locator('button').count(),0);
 await p.locator('#photoPickerClear').click();
 assert.equal(await pickerGrid.locator('button').count(),1);
 await search.fill('12月2日');
 await p.keyboard.press('Enter');
 assert.equal(await p.evaluate(()=>document.activeElement.dataset.photoIndex),'116');
 await p.keyboard.press('Enter');
 assert.equal(await p.locator('#fullPhotoCount').innerText(),'117 / 125');
 await pickerButton.click();
 assert.equal(await search.inputValue(),'12月2日');
 assert.equal(await p.getByRole('button',{name:'视频',exact:true}).getAttribute('aria-pressed'),'true');
 assert.equal(await pickerGrid.locator('[aria-current="true"]').getAttribute('data-photo-index'),'116');
 await p.evaluate(()=>closePhotoViewer());
 assert.equal(await p.locator('#dialogLayer').isHidden(),true);
 assert.equal(await p.locator('#photoViewer').isHidden(),true);
 await p.evaluate(()=>showPhoto([{id:'only-photo',date:'2026-06-12',src:DEMO_PHOTOS[0]}],0));
 assert.equal(await pickerButton.isDisabled(),true);
 await p.keyboard.press('Escape');
 await p.setViewportSize({width:390,height:844});
 await p.locator('[data-tab="years"]').click();
 const collectionSearch=p.locator('#collectionSearch');
 await collectionSearch.tap();
 assert.match(await p.locator('#photoPickerEmpty').innerText(),/添加照片或连接手机相册/);
 await p.keyboard.press('Escape');
 await p.evaluate(()=>{
  const src=DEMO_PHOTOS[0];
  state.gallery=[{id:'device-video-410',date:'2026-11-12',filename:'老街.mp4',kind:'video',src}];
  state.dailyPhotos=[{id:'daily-lane',date:'2026-11-14',caption:'老街散步',src}];
  state.books.push({id:'test-search-book',pages:[{id:'undated-lane',date:'',filename:'老街夜色.jpg',src}]});
 });
 await collectionSearch.tap();
 await search.fill('老街');
 assert.equal(await pickerGrid.locator('button').count(),3);
 await pickerGrid.getByRole('button',{name:/老街夜色/}).tap();
 assert.equal(await p.locator('#fullPhotoCount').innerText(),'3 / 3');
 await p.locator('#fullPhotoPrev').tap();
 assert.equal(await p.locator('#playVideo').isVisible(),true);
 await p.keyboard.press('Escape');
 assert.equal(await search.inputValue(),'老街');
 assert.match(await pickerGrid.locator('[aria-current="true"]').getAttribute('aria-label'),/老街.mp4/);
 await p.evaluate(()=>window.onGalleryPermissionChanged());
 assert.equal(await pickerGrid.count(),0);
 await collectionSearch.tap();
 await search.fill('老街');
 assert.equal(await pickerGrid.locator('button').count(),2);
 await p.keyboard.press('Escape');
 await p.locator('[data-tab="settings"]').click();await p.locator('#nightMode').uncheck();
 await p.locator('#engineInfo').click();assert.match(await p.locator('.viewer-license').first().textContent(),/Permission is hereby granted/);
 await p.keyboard.press('Escape');
 assert.deepEqual(errors,[]);await browser.close();
 console.log('PASS photo gestures, bounded thumbnail pages, local date/name/caption search, photo/video filters, preserved search and zoom, and responsive layout.');
})().catch(e=>{console.error(e);process.exit(1)});
