package com.flipyear.album;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.provider.OpenableColumns;
import android.view.*;
import android.webkit.MimeTypeMap;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.*;

/** A single local workspace for optional neural models and external open-source editors. */
public final class LocalAiStudioActivity extends Activity {
    static final int REQUEST=453;
    private static final int MODEL_FILE=701,RESULT_FILE=702,EXPORT_FILE=703,COPY_FILE=704;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private volatile boolean dead;
    private boolean busy;
    private volatile boolean repairCancelled;
    private volatile Thread repairThread;
    private PhotoWorkService.Handle backgroundWork;
    private Uri input;
    private String book,date,name;
    private Bitmap original,output;
    private AiBrushView canvas;
    private TextView info,status,modelStatus;
    private Spinner mode;
    private SeekBar strength;
    private Button importModel,go,clear,compare,save,album,shareDream,shareRaw,importResult,copyOriginal,deleteModel;
    private int pendingMode;
    private ExtraModels extras;
    private File dir(){return new File(getFilesDir(),"local-ai-models");}
    private File model(int m){return new File(dir(),LocalAiModels.NAMES[m]);}
    private int dp(float n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private TextView label(String message,int sp){TextView t=new TextView(this);t.setText(message);t.setTextSize(sp);t.setTextColor(0xff263b34);t.setPadding(0,dp(4),0,dp(4));return t;}
    private Button button(LinearLayout parent,String text,Runnable action){Button b=new Button(this);b.setText(text);b.setAllCaps(false);b.setOnClickListener(v->action.run());parent.addView(b,new LinearLayout.LayoutParams(-1,dp(48)));return b;}
    @Override public void onCreate(Bundle state){
        super.onCreate(state);extras=new ExtraModels(this);
        Intent i=getIntent();book=safe(i.getStringExtra(AiUpscaleActivity.BOOK));date=safe(i.getStringExtra(AiUpscaleActivity.DATE));name=safe(i.getStringExtra(AiUpscaleActivity.NAME));
        if(state!=null)pendingMode=state.getInt("pendingMode",0);
        build();try{input=OriginalMedia.photoUri(this,i.getStringExtra(AiUpscaleActivity.SOURCE));}
        catch(Exception ex){status.setText("原片不可用："+err(ex));return;}
        busy=true;update();
        worker.execute(()->{
            try{
                int memory=((ActivityManager)getSystemService(ACTIVITY_SERVICE)).getMemoryClass();
                Bitmap ready=PhotoDecoder.decode(getContentResolver(),input,memory<192?1600:memory<320?2048:3072);
                runOnUiThread(()->{if(dead){ready.recycle();return;}original=ready;canvas.photo(ready);busy=false;info.setText("本地编辑尺寸 "+ready.getWidth()+" × "+ready.getHeight()+"；原照片不修改");status.setText("先选择模型，再涂抹区域。");update();});
            }catch(Exception|OutOfMemoryError e){failure(e);}
        });
    }
    @Override protected void onSaveInstanceState(Bundle out){out.putInt("pendingMode",pendingMode);super.onSaveInstanceState(out);}
    private static String safe(String s){return s==null?"":s;}
    private static String err(Throwable e){return e.getMessage()==null?e.getClass().getSimpleName():e.getMessage();}
    private void build(){
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setPadding(dp(16),dp(12),dp(16),dp(16));root.setBackgroundColor(0xfff7f5ef);
        TextView title=label("AI 修图工具箱",23);title.setTypeface(null,Typeface.BOLD);root.addView(title);
        root.addView(label("手机本地推理，无付费接口；仅在你主动选择时打开其他修图软件。",13));
        info=label("正在读取照片…",13);root.addView(info);
        canvas=new AiBrushView(this);root.addView(canvas,new LinearLayout.LayoutParams(-1,dp(320)));
        root.addView(label("本地 AI 模型",17));mode=new Spinner(this);
        ArrayAdapter<String> a=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,new String[]{"LaMa · 涂抹消除","Skin Retouching · 人像局部精修（ABPN）"});
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);mode.setAdapter(a);root.addView(mode,new LinearLayout.LayoutParams(-1,dp(50)));
        mode.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
            public void onItemSelected(AdapterView<?> p,View v,int pos,long id){update();}
            public void onNothingSelected(AdapterView<?> p){}
        });
        modelStatus=label("",13);root.addView(modelStatus);
        importModel=button(root,"导入模型包或旧版完整 APK",()->pickModel());
        deleteModel=button(root,"清理当前模型文件",()->removeModel());
        if(!extras.contains(model(0))||!extras.contains(model(1)))button(root,"获取免费模型、说明",()->showModels());
        root.addView(label("画笔 · 在皮肤或杂物上涂抹，避开眼睛、嘴唇和头发",13));
        SeekBar brush=new SeekBar(this);brush.setMax(96);brush.setProgress(24);brush.setOnSeekBarChangeListener(listener(p->canvas.radius=dp(8+p)));root.addView(brush);
        root.addView(label("人像精修强度（消除模式忽略）",13));
        strength=new SeekBar(this);strength.setMax(100);strength.setProgress(70);root.addView(strength);
        clear=button(root,"清除涂抹 / 重新选区",()->{canvas.preview=false;canvas.clear();discard();status.setText("已清除选区");update();});
        go=button(root,"开始本地 AI 修图",()->process());
        compare=button(root,"切换原图 / 修后",()->{canvas.preview=!canvas.preview;canvas.invalidate();});
        save=button(root,"另存修后 PNG 到手机",()->createDocument(EXPORT_FILE,"image/png","FlipYear-AI-"+System.currentTimeMillis()+".png"));
        album=button(root,"保存到当前 FlipYear 相册",()->saveAlbum());
        status=label("准备中",14);status.setTextColor(0xff23634d);root.addView(status);
        root.addView(label("免费生成式修图与专业调色",17));
        shareDream=button(root,"打开 Local Dream（独立应用）",()->shareTo("io.github.xororz.localdream","https://github.com/xororz/local-dream/releases","Local Dream"));
        shareRaw=button(root,"使用 CalibRaw 调色（独立应用）",()->shareTo("de.duecki.calibraw","https://github.com/Duecki1/CalibRaw/releases","CalibRaw"));
        root.addView(label("如果外部应用不支持分享接收，请先保存原片副本，再在外部应用导入。修好后选择下方回导。",12));
        copyOriginal=button(root,"另存原片副本给外部工具",()->createDocument(COPY_FILE,mime(),shareFilename()));
        importResult=button(root,"从手机导入外部修图结果",()->pick(RESULT_FILE,"image/*"));
        button(root,"返回原有高清化 / Real-ESRGAN",()->onBackPressed());
        ScrollView scroll=new ScrollView(this);scroll.addView(root);setContentView(scroll);update();
    }
    private interface IntSink {void accept(int progress);}
    private SeekBar.OnSeekBarChangeListener listener(IntSink cb){return new SeekBar.OnSeekBarChangeListener(){
        public void onProgressChanged(SeekBar s,int v,boolean f){cb.accept(v);}
        public void onStartTrackingTouch(SeekBar s){}public void onStopTrackingTouch(SeekBar s){}
    };}
    private void update(){
        if(status==null||go==null||shareDream==null||shareRaw==null||copyOriginal==null||importResult==null)return;
        boolean idle=!busy&&original!=null;int m=mode.getSelectedItemPosition();if(m<0)m=0;
        boolean included=extras.contains(model(m)),installed=extras.ready(model(m));
        importModel.setVisibility(included?View.GONE:View.VISIBLE);
        modelStatus.setText(included?"已内置，首次使用自动解压 · 离线可用":installed?"已导入模型 · 手机离线可用":"模型尚未导入 · "+(m==0?"约 208MB（LaMa）":"约 54MB（ABPN 主精修网络）"));
        mode.setEnabled(!busy);strength.setEnabled(idle&&m==1);canvas.enabled=idle;
        importModel.setEnabled(!busy);deleteModel.setEnabled(!busy&&model(m).isFile());
        go.setEnabled(idle&&installed);clear.setEnabled(idle);compare.setEnabled(idle&&output!=null);save.setEnabled(idle&&output!=null);
        album.setEnabled(idle&&output!=null&&!book.isEmpty());shareDream.setEnabled(idle);shareRaw.setEnabled(idle);copyOriginal.setEnabled(idle);importResult.setEnabled(idle);
    }
    private void showModels(){
        if(busy)return;
        int m=mode.getSelectedItemPosition();
        if(m==0)new AlertDialog.Builder(this).setTitle("LaMa 免费模型").setMessage("下载 lama_fp32.onnx，或直接导入随版本提供的 ZIP 模型包。文件通过固定 SHA-256 校验，处理在手机 CPU 上完成。")
            .setPositiveButton("下载 ONNX",(d,w)->openUrl("https://huggingface.co/sapienkit/LaMa-ONNX/resolve/main/lama_fp32.onnx"))
            .setNegativeButton("返回",null).show();
        else new AlertDialog.Builder(this).setTitle("Skin Retouching 主精修网络").setMessage("请选择随版本提供的 ZIP 模型包或 retouch_generator.onnx。它只运行 ABPN 主精修网络，手动涂抹限制调整范围，不是包含人脸检测和自动瑕疵识别的完整 ModelScope 流程。")
            .setPositiveButton("查看上游模型",(d,w)->openUrl("https://www.modelscope.cn/models/iic/cv_unet_skin_retouching_torch/summary")).setNegativeButton("返回",null).show();
    }
    private void openUrl(String url){try{startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(url)));}catch(ActivityNotFoundException e){status.setText("手机没有浏览器。");}}
    private void pick(int req,String type){try{startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(type),req);}catch(ActivityNotFoundException e){status.setText("手机没有可用的文件选择器。");}}
    private void pickModel(){pendingMode=mode.getSelectedItemPosition();pick(MODEL_FILE,"*/*");}
    private void removeModel(){int m=mode.getSelectedItemPosition();new AlertDialog.Builder(this).setMessage("删除此模型的本地副本？内置模型可重新解压。原片与已保存照片不变。").setNegativeButton("取消",null).setPositiveButton("删除",(d,w)->{status.setText(model(m).delete()?"模型已清理":"模型未能清理");update();}).show();}
    private void failure(Throwable e){runOnUiThread(()->{if(dead)return;busy=false;status.setText("未完成："+err(e));update();});}
    private void checkIdentity(OriginalBytes.Identity identity,int m)throws IOException {
        String expected=m==0?LocalAiModels.LAMA_SHA:LocalAiModels.SKIN_SHA;
        if(!identity.checksum.equals(expected))throw new IOException("模型 SHA-256 不匹配，请选择此版提供的模型包");
    }
    private long maxModelBytes(int m){return m==0?220_000_000L:70_000_000L;}
    private void importModel(Uri uri,int m){
        busy=true;status.setText("正在复制并检查模型…");update();
        worker.execute(()->{
            File[] temp={new File(dir(),LocalAiModels.NAMES[0]+".part"),new File(dir(),LocalAiModels.NAMES[1]+".part")};
            boolean[] loaded={false,false};
            try{
                if(!dir().isDirectory()&&!dir().mkdirs())throw new IOException("模型目录不可用");
                for(File file:temp)file.delete();
                try(InputStream source=getContentResolver().openInputStream(uri)){
                    if(source==null)throw new IOException("无法读取模型");
                    BufferedInputStream in=new BufferedInputStream(source);in.mark(4);int p=in.read(),k=in.read();in.reset();
                    if(p==0x50&&k==0x4b){
                        try(ZipInputStream zip=new ZipInputStream(in)){
                            ZipEntry entry;int count=0;
                            while((entry=zip.getNextEntry())!=null){
                                if(count==0&&FullModelRestore.accepts(entry)){
                                    int restored=FullModelRestore.restore(getFilesDir(),zip,entry,index->
                                        runOnUiThread(()->{if(!dead)status.setText("核对旧安装包模型 "+index+" / 6…");}));
                                    runOnUiThread(()->{
                                        if(dead)return;
                                        busy=false;status.setText("6 个模型已就绪，本次恢复 "+restored+" 个。");
                                        update();
                                    });
                                    return;
                                }
                                if(++count>10||entry.isDirectory())throw new IOException("模型包内容不符合要求");
                                String n=entry.getName();int index=n.equals(LocalAiModels.NAMES[0])?0:n.equals(LocalAiModels.NAMES[1])?1:-1;
                                if(index>=0){
                                    if(loaded[index])throw new IOException("模型包中存在重复模型");
                                    try(FileOutputStream out=new FileOutputStream(temp[index])){checkIdentity(OriginalBytes.transfer(zip,out,maxModelBytes(index)),index);out.getFD().sync();}
                                    loaded[index]=true;
                                } else if(n.equals("README.md")||n.equals("MODEL-SOURCES.txt")||n.equals("Apache-2.0.txt")){
                                    OriginalBytes.transfer(zip,null,128_000);
                                } else throw new IOException("模型包含未识别文件");
                                zip.closeEntry();
                            }
                        }
                        if(!loaded[0]||!loaded[1])throw new IOException("模型包不完整");
                    }else{
                        try(FileOutputStream out=new FileOutputStream(temp[m])){checkIdentity(OriginalBytes.transfer(in,out,maxModelBytes(m)),m);out.getFD().sync();}
                        loaded[m]=true;
                    }
                }
                for(int i=0;i<2;i++)if(loaded[i])LocalAiModels.validate(temp[i],i);
                for(int i=0;i<2;i++)if(loaded[i]&&!temp[i].renameTo(model(i)))throw new IOException("模型安装失败");
                runOnUiThread(()->{if(dead)return;busy=false;status.setText("模型已通过校验，可以离线处理。");update();});
            }catch(Exception|LinkageError|OutOfMemoryError e){failure(e);}
            finally{for(File file:temp)file.delete();}
        });
    }
    private void discard(){if(output!=null){canvas.result=null;output.recycle();output=null;}}
    private void process(){
        if(busy||original==null)return;
        int m=mode.getSelectedItemPosition();File file=model(m);
        if(!extras.ready(file))return;
        final float level=strength.getProgress()/100f;
        final Bitmap mask=canvas.mask.copy(Bitmap.Config.ARGB_8888,false);
        if(mask==null){status.setText("内存不足。");return;}
        backgroundWork=PhotoWorkService.start(this,"FlipYear · 局部 AI 修图",this::stopRepair,status,null);
        if(backgroundWork==null){mask.recycle();return;}
        repairCancelled=false;busy=true;status.setText("正在本地运行真实 ONNX 网络；切到后台也可继续。");update();
        worker.execute(()->{
            repairThread=Thread.currentThread();
            try{
                if(repairCancelled)throw new CancellationException();
                File verified=extras.prepare(file,m==0?LocalAiModels.LAMA_SHA:LocalAiModels.SKIN_SHA,maxModelBytes(m));
                if(repairCancelled)throw new CancellationException();
                Bitmap edited=LocalAiModels.edit(original,mask,verified,m,level);
                runOnUiThread(()->{if(dead){edited.recycle();return;}if(repairCancelled){edited.recycle();finishRepair(false,"已停止，原片保留。");return;}discard();output=edited;canvas.result=edited;canvas.preview=true;canvas.invalidate();finishRepair(true,"本地推理完成。可切换原图或另存副本。");});
            }catch(Exception|LinkageError|OutOfMemoryError e){runOnUiThread(()->{if(!dead)finishRepair(false,repairCancelled?"已停止，原片保留。":"未完成："+err(e));});}
            finally{mask.recycle();repairThread=null;Thread.interrupted();}
        });
    }
    private void stopRepair(){repairCancelled=true;Thread t=repairThread;if(t!=null)t.interrupt();status.setText("正在停止，等待当前推理结束…");}
    private void finishRepair(boolean ok,String message){if(backgroundWork!=null){backgroundWork.finish(ok,message);backgroundWork=null;}busy=false;status.setText(message);update();}
    private void createDocument(int req,String mime,String title){
        if(busy)return;
        try{startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(mime).putExtra(Intent.EXTRA_TITLE,title),req);}
        catch(ActivityNotFoundException e){status.setText("无法打开保存位置。");}
    }
    private String mime(){String type=getContentResolver().getType(input);if(type!=null&&type.startsWith("image/"))return type;String ext=extension();String resolved=MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);return resolved==null?"image/*":resolved;}
    private String extension(){String e=MimeTypeMap.getFileExtensionFromUrl(name);if(e==null||e.isEmpty()){String t=getContentResolver().getType(input);e=t==null?"":MimeTypeMap.getSingleton().getExtensionFromMimeType(t);}e=e==null?"":e.toLowerCase(Locale.US);return e.matches("jpg|jpeg|png|webp|heic|heif|avif|dng|gif|bmp|tif|tiff")?e:"img";}
    private String shareFilename(){return "FlipYear原片-"+System.currentTimeMillis()+"."+extension();}
    private void shareTo(String pkg,String url,String label){
        if(busy)return;busy=true;update();status.setText("正在准备原片副本，等待你选择外部应用…");
        worker.execute(()->{
            File f=null;
            try{
                File dir=AiShareProvider.directory(this);if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException("临时分享目录不可用");
                File[] files=dir.listFiles();if(files!=null)for(File old:files)if(System.currentTimeMillis()-old.lastModified()>86400000L)old.delete();
                f=new File(dir,UUID.randomUUID()+"."+extension());
                try(InputStream in=getContentResolver().openInputStream(input);FileOutputStream out=new FileOutputStream(f)){OriginalBytes.transfer(in,out,AlbumArchive.MAX_VIDEO);}
                final File staged=f;f=null;
                runOnUiThread(()->{
                    if(dead){staged.delete();return;}busy=false;update();
                    Uri uri=AiShareProvider.uri(this,staged);
                    Intent share=new Intent(Intent.ACTION_SEND).setPackage(pkg).setType(mime()).putExtra(Intent.EXTRA_STREAM,uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    share.setClipData(ClipData.newRawUri("FlipYear photo",uri));
                    try{startActivity(share);status.setText("已交给 "+label+"。编辑完成后回到工具箱回导。");}
                    catch(ActivityNotFoundException e){
                        staged.delete();Intent launch=getPackageManager().getLaunchIntentForPackage(pkg);
                        if(launch!=null)new AlertDialog.Builder(this).setTitle(label).setMessage("此版本不接收直接分享。请先另存原片副本，再在该工具中导入。").setPositiveButton("打开应用",(d,w)->startActivity(launch)).setNegativeButton("返回",null).show();
                        else new AlertDialog.Builder(this).setTitle(label).setMessage("未检测到支持分享的已安装版本。可以从项目发布页免费下载安装。").setPositiveButton("下载地址",(d,w)->openUrl(url)).setNegativeButton("取消",null).show();
                    }
                });
            }catch(Exception|OutOfMemoryError e){failure(e);}finally{if(f!=null)f.delete();}
        });
    }
    private void saveAlbum(){
        if(busy||output==null||book.isEmpty())return;busy=true;update();
        Bitmap image=output;worker.execute(()->{
            File f=null;
            try{
                String token=UUID.randomUUID().toString();f=AiUpscaleActivity.staged(this,token);
                try(FileOutputStream stream=new FileOutputStream(f)){if(!image.compress(Bitmap.CompressFormat.PNG,100,stream))throw new IOException("PNG 编码失败");stream.getFD().sync();}
                if(f.length()<=0||f.length()>AlbumArchive.MAX_VIDEO)throw new IOException("输出文件大小无效");
                File done=f;f=null;
                runOnUiThread(()->{if(dead){done.delete();return;}busy=false;setResult(RESULT_OK,new Intent().putExtra(AiUpscaleActivity.TOKEN,token).putExtra(AiUpscaleActivity.BOOK,book).putExtra(AiUpscaleActivity.DATE,date).putExtra(AiUpscaleActivity.NAME,"FlipYear-AI-"+System.currentTimeMillis()+".png"));finish();});
            }catch(Exception|OutOfMemoryError e){failure(e);}finally{if(f!=null)f.delete();}
        });
    }
    @Override protected void onActivityResult(int req,int code,Intent data){
        super.onActivityResult(req,code,data);if(code!=RESULT_OK||data==null||data.getData()==null)return;
        final Uri uri=data.getData();
        if(req==MODEL_FILE){importModel(uri,pendingMode);return;}
        if(req==EXPORT_FILE||req==COPY_FILE){
            if(busy||(req==EXPORT_FILE&&output==null))return;busy=true;update();
            worker.execute(()->{try{
                OriginalBytes.Identity identity;
                if(req==COPY_FILE)try(InputStream in=getContentResolver().openInputStream(input);OutputStream out=getContentResolver().openOutputStream(uri,"wt")){if(out==null)throw new IOException("无法写入");identity=OriginalBytes.transfer(in,out,AlbumArchive.MAX_VIDEO);}
                else {
                    File temp=File.createTempFile("ai-export",".png",getCacheDir());
                    try{try(FileOutputStream f=new FileOutputStream(temp)){if(!output.compress(Bitmap.CompressFormat.PNG,100,f))throw new IOException("PNG 编码失败");}
                        try(InputStream in=new FileInputStream(temp);OutputStream out=getContentResolver().openOutputStream(uri,"wt")){if(out==null)throw new IOException("无法写入");identity=OriginalBytes.transfer(in,out,AlbumArchive.MAX_VIDEO);}
                    }finally{temp.delete();}
                }
                try(InputStream in=getContentResolver().openInputStream(uri)){OriginalBytes.transfer(in,null,AlbumArchive.MAX_VIDEO).require(identity.size,identity.checksum);}
                runOnUiThread(()->{if(dead)return;busy=false;status.setText("已独立保存副本，字节校验通过。");update();});
            }catch(Exception|OutOfMemoryError e){failure(e);}});
        } else if(req==RESULT_FILE){
            busy=true;update();worker.execute(()->{try{
                Bitmap edited=PhotoDecoder.decode(getContentResolver(),uri,3072);
                runOnUiThread(()->{if(dead){edited.recycle();return;}discard();output=edited;canvas.result=edited;canvas.preview=true;canvas.invalidate();busy=false;status.setText("外部图片已回导（长边上限 3072px），可保存 PNG。");update();});
            }catch(Exception|OutOfMemoryError e){failure(e);}});
        }
    }
    @Override public void onBackPressed(){if(backgroundWork!=null){new AlertDialog.Builder(this).setMessage("局部修图可以继续在后台运行。").setNegativeButton("后台继续",(d,w)->moveTaskToBack(true)).setNeutralButton("留在这里",null).setPositiveButton("停止",(d,w)->stopRepair()).show();return;}if(busy){Toast.makeText(this,"正在运行或保存，请等待完成。",Toast.LENGTH_SHORT).show();return;}super.onBackPressed();}
    @Override protected void onDestroy(){if(backgroundWork!=null){stopRepair();backgroundWork.finish(false,null);backgroundWork=null;}dead=true;worker.shutdown();if(!busy){discard();if(canvas.mask!=null)canvas.mask.recycle();if(original!=null)original.recycle();}super.onDestroy();}
}
