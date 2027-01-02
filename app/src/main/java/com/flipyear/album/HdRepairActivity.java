package com.flipyear.album;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.net.Uri;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import com.flipyear.upscale.Upscaler;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.*;

/** Offline specialist restoration independent of the preceding LaMa/skin model directory. */
public final class HdRepairActivity extends Activity {
    static final int REQUEST=454;
    private static final int IMPORT=721,EXPORT=722,REFERENCE=723,LEARN_PAIR=724,LEARN_ONLY=725,LEARN_SAVE=726,LEARN_LOAD=727;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private volatile boolean dead,cancelled;
    private volatile Thread activeThread;
    private boolean busy,processing;
    private PhotoWorkService.Handle backgroundWork;
    private Uri source,reference;
    private ExtraModels extras;
    private Button guide,clearGuide;
    private CheckBox highScale;
    private int lastMode=8,textureStrength=85,otherStrength=65;
    private String book,date,name;
    private Bitmap original,result;
    private FourXJob fullJob;
    private Bitmap fullBase;
    private File fullInput;
    private int steps;
    private RetouchView preview;
    private TextView status,modelStatus,dimensions,hint,strengthLabel,qualityLabel;
    private Spinner mode,quality;
    private SeekBar strength;
    private CheckBox doubleSize,keepColor,chain;
    private Button importButton,deleteButton,run,stop,saveAlbum,saveFile,compare,reset;
    private boolean showOriginal;
    private LinearLayout manual;
    private Button advanced,smart,learn,huge;
    private long started;
    private String stage;
    private long seconds(){return (android.os.SystemClock.elapsedRealtime()-started)/1000;}
    private void showStage(){status.setText(stage+" · "+seconds()+" 秒");}
    private final Runnable timer=new Runnable(){
        public void run(){
            if(dead||!processing)return;
            showStage();status.postDelayed(this,1000);
        }
    };
    private int memory;
    private File directory(){return new File(getFilesDir(),"hd-repair-models");}
    private File model(int i){return new File(directory(),HdRepairModels.NAMES[i]);}
    private boolean installed(int i){return extras.ready(model(i));}
    private File prepare(int i)throws IOException{
        return extras.prepare(model(i),HdRepairModels.SHA[i],HdRepairModels.LIMITS[i]);
    }
    private boolean anyModel(){for(int n=0;n<HdRepairModels.NAMES.length;n++)if(model(n).isFile())return true;return false;}
    private int dp(float x){return Math.round(x*getResources().getDisplayMetrics().density);}
    private String str(String x){return x==null?"":x;}
    private String message(Throwable t){return t.getMessage()==null?t.getClass().getSimpleName():t.getMessage();}
    private TextView label(String text,int font){TextView t=new TextView(this);t.setTextColor(0xff273b35);t.setTextSize(font);t.setText(text);t.setPadding(0,dp(5),0,dp(5));return t;}
    private Button button(LinearLayout p,String text,Runnable r){Button b=new Button(this);b.setText(text);b.setAllCaps(false);b.setOnClickListener(v->r.run());p.addView(b,new LinearLayout.LayoutParams(-1,dp(48)));return b;}
    private Spinner spinner(LinearLayout p,String... entries){Spinner s=new Spinner(this);ArrayAdapter<String> a=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,entries);a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);s.setAdapter(a);p.addView(s,new LinearLayout.LayoutParams(-1,dp(50)));return s;}
    @Override protected void onCreate(Bundle saved){
        super.onCreate(saved);extras=new ExtraModels(this);Intent i=getIntent();book=str(i.getStringExtra(AiUpscaleActivity.BOOK));date=str(i.getStringExtra(AiUpscaleActivity.DATE));name=str(i.getStringExtra(AiUpscaleActivity.NAME));
        memory=((ActivityManager)getSystemService(ACTIVITY_SERVICE)).getMemoryClass();
        build();
        try{source=OriginalMedia.photoUri(this,i.getStringExtra(AiUpscaleActivity.SOURCE));}
        catch(Exception e){status.setText("原片不可用："+message(e));return;}
        busy=true;refresh();worker.execute(()->{
            try{
                String id=i.getStringExtra(AiUpscaleActivity.SOURCE),hash=str(i.getStringExtra(AiUpscaleActivity.HASH));
                long expected=i.getLongExtra(AiUpscaleActivity.BYTES,0);
                if(AlbumArchive.photoId(id)&&expected>0&&!hash.isEmpty())OriginalBytes.verify(CustomMedia.file(this,id),expected,hash);
                Bitmap b=PhotoDecoder.decode(getContentResolver(),source,memory<192?1600:memory<320?2048:3072);
                runOnUiThread(()->{if(dead){b.recycle();return;}original=b;preview.setImageBitmap(b);dimensions.setText("编辑预览 "+b.getWidth()+" × "+b.getHeight()+" · 原片完整保留");busy=false;status.setText("将根据照片和可用模型自动处理。");refresh();
                    if(saved==null&&i.getBooleanExtra(AiUpscaleActivity.AUTO,false))processAuto();
                });
            }catch(Exception|OutOfMemoryError e){failed(e);}
        });
    }
    private void build(){
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setPadding(dp(16),dp(12),dp(16),dp(20));root.setBackgroundColor(0xfff7f5ef);
        TextView heading=label("AI 精修工作室",23);heading.setTypeface(null,Typeface.BOLD);root.addView(heading);
        root.addView(label("免费本地模型 · 原片保留",13));
        dimensions=label("正在读取原片…",13);root.addView(dimensions);
        preview=new RetouchView(this);preview.open=this::detail;preview.setScaleType(ImageView.ScaleType.FIT_CENTER);preview.setBackgroundColor(0xff15201d);root.addView(preview,new LinearLayout.LayoutParams(-1,dp(320)));
        status=label("读取并校验原片…",14);status.setTextColor(0xff276348);root.addView(status);
        smart=button(root,"一键自动修图",this::processAuto);
        stop=button(root,"停止处理",this::stopProcessing);
        learn=button(root,"学习修图风格",this::learningMenu);
        huge=button(root,"原片超高清 · 8 至 20 倍",()->{
            Intent next=new Intent(this,AiUpscaleActivity.class);
            Intent from=getIntent();
            next.putExtras(from).putExtra(AiUpscaleActivity.AUTO,false).putExtra("hugeDefault",true);
            startActivityForResult(next,746);
        });
        advanced=button(root,"手动调整与模型管理",()->{
            boolean open=manual.getVisibility()!=View.VISIBLE;
            manual.setVisibility(open?View.VISIBLE:View.GONE);
            advanced.setText(open?"收起手动设置":"手动调整与模型管理");
        });
        manual=new LinearLayout(this);manual.setOrientation(LinearLayout.VERTICAL);manual.setVisibility(View.GONE);root.addView(manual);
        manual.addView(label("修复方式",17));
        mode=spinner(manual,"人脸高清重建 · GFPGAN v1.4","全图去运动模糊 · NAFNet",
            "自然光影 · AI 自动选择","暗光细节恢复 · Retinexformer","快速暗光恢复 · IAT",
            "欠曝 / 过曝校正 · IAT","黑白照片上色 · DDColor","全图纹理高清 2× · Real-ESRGAN","织物细节精修 · 蕾丝与浅色纹理");
        mode.setSelection(8);
        hint=label("",13);manual.addView(hint);
        modelStatus=label("",13);manual.addView(modelStatus);
        highScale=new CheckBox(this);highScale.setText("改用 4× 输出（默认 2×，需要更多内存）");manual.addView(highScale);
        guide=button(manual,"可选 · 添加同一照片的精修参考图",()->pick(REFERENCE,"image/*"));
        clearGuide=button(manual,"移除参考图，改为单图处理",()->{reference=null;refresh();});
        importButton=button(manual,"导入模型包或旧版完整 APK",()->pick(IMPORT,"*/*"));
        deleteButton=button(manual,"清理高清模型的本地副本",()->new AlertDialog.Builder(this).setMessage("只删除已解压或导入的高清模型副本。内置模型可重新解压，其他模型需要重新导入。原片和相册不变。").setNegativeButton("取消",null).setPositiveButton("删除",(d,w)->{for(int n=0;n<HdRepairModels.NAMES.length;n++)model(n).delete();refresh();}).show());
        qualityLabel=label("去模糊工作尺寸（较大尺寸耗时更长）",13);manual.addView(qualityLabel);
        quality=spinner(manual,"长边 640 像素 · 快速测试","长边 960 像素 · 标准","长边 1536 像素 · 慢速精细","编辑原尺寸 · 很慢");quality.setSelection(1);
        doubleSize=new CheckBox(this);doubleSize.setText("小图输出 2×（人脸 AI 重建，背景普通放大）");doubleSize.setChecked(true);manual.addView(doubleSize);
        keepColor=new CheckBox(this);keepColor.setText("保留原色倾向，减少模型肤色偏差");keepColor.setChecked(true);manual.addView(keepColor);
        chain=new CheckBox(this);chain.setText("在当前修图结果上继续下一步");chain.setChecked(false);manual.addView(chain);
        strengthLabel=label("修复融合强度 85%",14);manual.addView(strengthLabel);
        strength=new SeekBar(this);strength.setMax(100);strength.setProgress(85);manual.addView(strength);
        strength.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){public void onProgressChanged(SeekBar b,int n,boolean u){strengthLabel.setText("修复融合强度 "+n+"%");}public void onStartTrackingTouch(SeekBar b){}public void onStopTrackingTouch(SeekBar b){}});
        run=button(manual,"开始本地神经网络修复",()->process());
        compare=button(root,"原片 / 滑动对比",()->toggle());
        reset=button(root,"恢复原片，清除当前编辑结果",()->resetResult());
        button(root,"查看细节 · 也可双击预览任意位置",()->detail(.5f,.5f));
        saveAlbum=button(root,"另存到当前相册",()->export(null));
        saveFile=button(root,"另存 PNG 到手机",()->pick(EXPORT,"image/png"));
        button(root,"返回",()->onBackPressed());
        mode.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){public void onItemSelected(AdapterView<?> p,View v,int pos,long id){
            if(lastMode==8 && pos!=8){textureStrength=strength.getProgress();strength.setProgress(otherStrength);}
            if(lastMode!=8 && pos==8){otherStrength=strength.getProgress();strength.setProgress(textureStrength);}
            lastMode=pos;refresh();}public void onNothingSelected(AdapterView<?> p){}});
        ScrollView scroll=new ScrollView(this);scroll.addView(root);setContentView(scroll);refresh();
    }
    private int selected(){return Math.max(0,mode.getSelectedItemPosition());}
    private boolean ready(){int m=selected();return m==0?installed(0)&&installed(1):m==1?installed(2):m==6?installed(3):true;}
    private void refresh(){
        if(run==null)return;
        int m=selected();boolean idle=!busy&&original!=null;
        String[] hints={
            "自动定位并重建最多 4 张较大人脸；生成细节不保证等于原貌，建议先用 40% 至 65%。",
            "真实运动去模糊网络，按区块处理。严重失焦或不可辨认的文字不保证恢复。",
            "按照片明暗特征选择内置模型，温和调整光线与色彩，再融合到原片纹理。",
            "Retinexformer 暗光预测，保留输出原有尺寸及纹理；极暗区域仍可能有噪点。",
            "轻量 IAT 网络恢复暗部光照，通常适合快速尝试。",
            "IAT 曝光校正，改善欠曝和过曝光照。已完全剪白的像素无法真实恢复。",
            "自动推断黑白照片色彩，保留原图明度和细节；生成色彩不代表历史真实颜色。",
            "调用原有 Real-ESRGAN 神经网络进行全图 2× 放大；可在已有修图结果上使用。",
            "沿纹理方向增强细线，减轻白色花边过亮。单图可直接处理，推测的细节可能与实物有差异。可选同尺寸、同构图参考图，借用其浅色纹理，错位时请移除。"
        };
        hint.setText(hints[m]);
        highScale.setVisibility(m==8?View.VISIBLE:View.GONE);highScale.setEnabled(idle);
        guide.setVisibility(m==8?View.VISIBLE:View.GONE);guide.setEnabled(idle);
        guide.setText(reference==null?"可选 · 添加同一照片的精修参考图":"已选参考图 · 点击更换");
        clearGuide.setVisibility(m==8&&reference!=null?View.VISIBLE:View.GONE);clearGuide.setEnabled(idle);
        boolean included=extras.contains(model(0))&&extras.contains(model(1))&&extras.contains(model(2))&&extras.contains(model(3));
        importButton.setVisibility(included?View.GONE:View.VISIBLE);
        modelStatus.setText(ready()?(!included&&(m==0||m==1||m==6)?"可选模型已导入 · 离线可用":"模型已内置 · 免费离线"):m==0?"尚需导入 YuNet + GFPGAN（约 86MB）":m==1?"尚需导入 NAFNet（约 92MB）":"尚需导入 DDColor（约 57MB）");
        mode.setEnabled(!busy);quality.setEnabled(!busy&&m==1);quality.setVisibility(m==1?View.VISIBLE:View.GONE);qualityLabel.setVisibility(m==1?View.VISIBLE:View.GONE);doubleSize.setEnabled(!busy&&m==0&&memory>=192);doubleSize.setVisibility(m==0?View.VISIBLE:View.GONE);
        keepColor.setEnabled(!busy&&m>=2&&m<=5);keepColor.setVisibility(m>=2&&m<=5?View.VISIBLE:View.GONE);chain.setEnabled(idle&&result!=null);
        strength.setEnabled(idle);importButton.setEnabled(!busy);deleteButton.setEnabled(!busy&&anyModel());
        smart.setEnabled(idle);smart.setVisibility(processing?View.GONE:View.VISIBLE);
        learn.setEnabled(idle);learn.setText("学习修图风格 · "+PersonalStyle.count(this)+" 个有效样本");
        huge.setEnabled(idle);advanced.setEnabled(!busy);stop.setVisibility(processing?View.VISIBLE:View.GONE);
        run.setEnabled(idle&&ready());stop.setEnabled(processing&&!cancelled);
        compare.setEnabled(idle&&result!=null);reset.setEnabled(idle&&result!=null);saveAlbum.setEnabled(idle&&result!=null&&!book.isEmpty());saveFile.setEnabled(idle&&result!=null);
    }
    private void learningMenu(){
        if(busy||original==null)return;
        String[] choices={
            "导入这张原图的 GPT / AI 精修图",
            "批量导入仅有的精修图（学习整体色调）",
            "喜欢当前修图效果，加入学习",
            "备份个人学习参数",
            "恢复或合并学习备份",
            "清除个人学习参数"
        };
        new AlertDialog.Builder(this).setTitle("个人修图学习").setItems(choices,(dialog,n)->{
            if(n==0)pick(LEARN_PAIR,"image/*");
            else if(n==1)try{
                Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true);
                startActivityForResult(i,LEARN_ONLY);
            }catch(Exception e){status.setText("无法打开照片选择器");}
            else if(n==2){if(result==null)status.setText("请先完成一次修图");else learnFrom(null,true);}
            else if(n==3)try{
                startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE,"FlipYear-style.fys"),LEARN_SAVE);
            }catch(Exception e){status.setText("无法打开备份位置");}
            else if(n==4)pick(LEARN_LOAD,"*/*");
            else new AlertDialog.Builder(this).setMessage("只清除由样本学到的参数，不删除任何照片或预装模型。")
                .setNegativeButton("取消",null).setPositiveButton("清除",(di,w)->{PersonalStyle.file(this).delete();refresh();status.setText("个人学习参数已清除");}).show();
        }).setNegativeButton("关闭",null).show();
    }
    private void learnFrom(java.util.List<Uri> uris,boolean pair){
        if(busy||original==null)return;
        backgroundWork=PhotoWorkService.start(this,"FlipYear · AI 精修",this::stopProcessing,status,null);
        if(backgroundWork==null)return;
        busy=true;processing=true;cancelled=false;started=android.os.SystemClock.elapsedRealtime();stage="正在学习样本…";timer.run();refresh();
        worker.execute(()->{
            activeThread=Thread.currentThread();
            try{
                java.util.List<StyleModel.Sample> samples=new ArrayList<>();
                if(uris==null)samples.add(PersonalStyle.sample(original,result));
                else for(Uri uri:uris){
                    if(cancelled||dead)throw new InterruptedException();
                    Bitmap ref=PhotoDecoder.decode(getContentResolver(),uri,512);
                    try{samples.add(PersonalStyle.sample(pair?original:null,ref));}finally{ref.recycle();}
                    post("已拟合 "+samples.size()+" / "+uris.size()+" 张");
                }
                if(cancelled||dead)throw new InterruptedException();
                StyleModel.merge(PersonalStyle.file(this),samples);
                runOnUiThread(()->{if(dead)return;status.removeCallbacks(timer);busy=false;processing=false;status.setText("学习完成，可重新自动修图。已保存 "+PersonalStyle.count(this)+" 个样本参数。");refresh();});
            }catch(Exception|OutOfMemoryError e){failed(e);}
            finally{activeThread=null;Thread.interrupted();if(dead){if(result!=null&&!result.isRecycled())result.recycle();if(original!=null&&!original.isRecycled())original.recycle();}}
        });
    }
    private void styleBackup(Uri uri,boolean load){
        if(busy)return;busy=true;refresh();
        worker.execute(()->{try{
            File model=PersonalStyle.file(this);
            if(load){try(InputStream in=getContentResolver().openInputStream(uri)){if(in==null)throw new IOException("备份不可读");StyleModel.merge(model,StyleModel.read(in));}}
            else {try(OutputStream out=getContentResolver().openOutputStream(uri,"wt")){if(out==null)throw new IOException("无法写入备份");StyleModel.write(out,StyleModel.load(model));}}
            runOnUiThread(()->{if(dead)return;busy=false;status.setText(load?"学习参数已合并，下一次自动修图生效":"学习参数已备份");refresh();});
        }catch(Exception e){failed(e);}});
    }
    private void pick(int request,String type){
        if(busy)return;
        try{Intent i=new Intent(request==EXPORT?Intent.ACTION_CREATE_DOCUMENT:Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(type);if(request==EXPORT)i.putExtra(Intent.EXTRA_TITLE,"FlipYear-HD-"+System.currentTimeMillis()+".png");startActivityForResult(i,request);}
        catch(ActivityNotFoundException e){status.setText("手机没有可用文件选择器。");}
    }
    private void stopProcessing(){
        cancelled=true;Thread t=activeThread;if(t!=null)t.interrupt();
        if(fullJob!=null){fullJob.stop();fullJob=null;releaseFull();failed(new InterruptedException());return;}
        stop.setEnabled(false);stage="正在结束当前区块…";showStage();
    }
    private void failed(Throwable e){runOnUiThread(()->{if(dead)return;status.removeCallbacks(timer);if(backgroundWork!=null){backgroundWork.finish(false,null);backgroundWork=null;}busy=false;processing=false;status.setText(cancelled?"已停止，原片保留。":"未完成："+message(e));cancelled=false;refresh();});}
    private void post(String text){runOnUiThread(()->{if(!dead&&processing&&!cancelled){stage=text;showStage();}});}
    private void importModels(Uri uri){
        if(busy)return;busy=true;status.setText("正在复制、校验 SHA-256 及模型结构…");refresh();
        worker.execute(()->{
            int countModels=HdRepairModels.NAMES.length;File[] staged=new File[countModels];boolean[] loaded=new boolean[countModels];
            try{
                if(!directory().isDirectory()&&!directory().mkdirs())throw new IOException("模型目录不可用");
                for(int n=0;n<countModels;n++){staged[n]=new File(directory(),HdRepairModels.NAMES[n]+".part");staged[n].delete();}
                try(InputStream raw=getContentResolver().openInputStream(uri)){
                    if(raw==null)throw new IOException("无法读取模型包");
                    BufferedInputStream stream=new BufferedInputStream(raw);stream.mark(4);int a=stream.read(),b=stream.read();stream.reset();
                    if(a==0x50&&b==0x4b){
                        try(ZipInputStream zip=new ZipInputStream(stream)){
                            ZipEntry entry;int count=0;
                            while((entry=zip.getNextEntry())!=null){
                                if(count==0&&FullModelRestore.accepts(entry)){
                                    int restored=FullModelRestore.restore(getFilesDir(),zip,entry,index->
                                        runOnUiThread(()->{if(!dead)status.setText("核对旧安装包模型 "+index+" / 6…");}));
                                    runOnUiThread(()->{
                                        if(dead)return;
                                        busy=false;status.setText("6 个模型已就绪，本次恢复 "+restored+" 个。");
                                        refresh();
                                    });
                                    return;
                                }
                                if(++count>12||entry.isDirectory())throw new IOException("模型包格式不正确");
                                String n=entry.getName();int index=Arrays.asList(HdRepairModels.NAMES).indexOf(n);
                                if(index>=0){if(loaded[index])throw new IOException("发现重复模型");copyModel(zip,staged[index],index);loaded[index]=true;}
                                else if(n.equals("README.md")||n.equals("MODEL-SOURCES.txt")||n.equals("GFPGAN-LICENSE.txt")||n.equals("YUNET-LICENSE.txt")||n.equals("NAFNET-LICENSE.txt")||n.equals("DDCOLOR-LICENSE.txt"))OriginalBytes.transfer(zip,null,128_000);
                                else throw new IOException("无法识别的包内文件："+n);
                                zip.closeEntry();
                            }
                        }
                        boolean haveModel=false;for(boolean one:loaded)haveModel|=one;if(!haveModel)throw new IOException("没有可安装模型");
                    }else{
                        File unknown=new File(directory(),"single.part");
                        try{
                            OriginalBytes.Identity identity;
                            try(FileOutputStream f=new FileOutputStream(unknown)){identity=OriginalBytes.transfer(stream,f,100_000_000L);f.getFD().sync();}
                            int n=Arrays.asList(HdRepairModels.SHA).indexOf(identity.checksum);if(n<0)throw new IOException("未知模型或 SHA-256 不符");
                            if(!unknown.renameTo(staged[n]))throw new IOException("无法暂存模型");loaded[n]=true;
                        }finally{unknown.delete();}
                    }
                }
                for(int n=0;n<countModels;n++)if(loaded[n])HdRepairModels.validate(staged[n],n);
                for(int n=0;n<countModels;n++)if(loaded[n]&&!staged[n].renameTo(model(n)))throw new IOException("模型安装失败");
                runOnUiThread(()->{if(dead)return;busy=false;status.setText("模型已验证安装。以后不需要联网。");refresh();});
            }catch(Exception|OutOfMemoryError|LinkageError e){failed(e);}
            finally{for(File f:staged)if(f!=null)f.delete();}
        });
    }
    private void copyModel(InputStream from,File target,int i)throws IOException{
        try(FileOutputStream out=new FileOutputStream(target)){
            OriginalBytes.Identity id=OriginalBytes.transfer(from,out,HdRepairModels.LIMITS[i]);
            if(!HdRepairModels.SHA[i].equals(id.checksum))throw new IOException("模型 SHA-256 不匹配："+HdRepairModels.NAMES[i]);out.getFD().sync();
        }
    }
    private Bitmap shrink(Bitmap input,int edge){
        int w=input.getWidth(),h=input.getHeight(),longest=Math.max(w,h);
        if(longest<=edge)return input;
        float ratio=edge/(float)longest;return Bitmap.createScaledBitmap(input,Math.max(1,Math.round(w*ratio)),Math.max(1,Math.round(h*ratio)),true);
    }
    private void processAuto(){process(true);}
    private void process(){process(false);}
    private void process(boolean auto){
        if(busy||original==null||(!auto&&!ready()))return;
        int m=auto?9:selected(),edge=new int[]{640,960,1536,3072}[Math.max(0,quality.getSelectedItemPosition())];
        float amount=auto?.85f:strength.getProgress()/100f;boolean doubleOutput=doubleSize.isChecked()&&memory>=192;
        boolean usePrevious=!auto&&chain.isChecked()&&result!=null,preserve=keepColor.isChecked();
        final Uri guideUri=m==8?reference:null;
        final int factor=highScale.isChecked()?4:2;
        final Bitmap input=usePrevious?result:original;final int step=usePrevious?steps+1:1;
        if(amount<=0){status.setText("请选择大于 0% 的修复强度。");return;}
        busy=true;processing=true;cancelled=false;
        if(auto){manual.setVisibility(View.GONE);advanced.setText("手动调整与模型管理");}
        started=android.os.SystemClock.elapsedRealtime();stage=auto?"正在分析照片…":"正在初始化离线模型…";timer.run();refresh();
        AutoEditor engine=auto?new AutoEditor(this,extras,memory,this::post,()->cancelled||dead,true):null;
        worker.execute(()->{
            activeThread=Thread.currentThread();Bitmap base=input,edited=null;
            try{
                if(m==1)base=shrink(input,edge);
                if(m==0||m==1||m==6)post("正在准备并校验离线模型，首次使用需要解压…");
                if(auto)edited=engine.run(base);
                else if(m==0)edited=HdRepairModels.faces(base,prepare(0),prepare(1),amount,doubleOutput,this::post,()->cancelled||dead);
                else if(m==1)edited=HdRepairModels.deblur(base,prepare(2),amount,this::post,()->cancelled||dead);
                else if(m==6)edited=PhotoToneModels.colorize(base,prepare(3),amount,this::post,()->cancelled||dead);
                else if(m==8)edited=PhotoToneModels.fabric(this,base,guideUri,factor,amount,memory,this::post,()->cancelled||dead);
                else if(m==7){
                    long pixels=(long)base.getWidth()*base.getHeight()*4;
                    if(pixels>16_000_000L)throw new IOException("2× 输出将超过安全像素上限，请先采用较小工作图，或回到原高清化分块输出。");
                    try(Upscaler up=new Upscaler(this)){
                        Upscaler.Options policy=new Upscaler.Options(Upscaler.Model.FAST_PHOTO,Upscaler.Backend.AUTO,2,80,
                            Math.max(1,Math.min(4,Runtime.getRuntime().availableProcessors()-1)),16_000_000L).withStrength(Math.round(amount*100));
                        edited=up.enhance(base,policy,(done,total,backend)->{
                            if(cancelled||dead)throw new CancellationException("已取消处理");
                            post("Real-ESRGAN "+done+"/"+total+" · "+backend);
                        }).bitmap;
                    }
                }else{
                    int tone=m==2?PhotoToneModels.choose(base):m==3?PhotoToneModels.LOW_FINE:m==4?PhotoToneModels.LOW_FAST:PhotoToneModels.EXPOSURE;
                    float blend=m==2&&tone==PhotoToneModels.EXPOSURE?amount*.65f:amount;
                    edited=PhotoToneModels.lighting(this,base,tone,blend,preserve,memory<192?256:320,this::post,()->cancelled||dead);
                }
                if(cancelled||dead)throw new InterruptedException("已取消处理");
                if(auto&&engine.neuralScale>0){
                    post("准备全图 AI 分块输入…");
                    File temp=null;
                    try{
                        temp=File.createTempFile("auto-full-",".png",getCacheDir());
                        int ew=edited.getWidth(),eh=edited.getHeight();int[] pixels=new int[ew];
                        try(LargePng.Writer out=new LargePng.Writer(temp,ew,eh)){
                            for(int y=0;y<eh;y++){if(cancelled||dead)throw new InterruptedException();edited.getPixels(pixels,0,ew,0,y,ew,1);out.row(pixels,0);}
                            out.finish();
                        }
                        try(FileOutputStream sync=new FileOutputStream(temp,true)){sync.getFD().sync();}
                        if(cancelled||dead)throw new InterruptedException();
                        final Bitmap prepared=edited;final File staged=temp;edited=null;temp=null;
                        runOnUiThread(()->beginFull(engine,prepared,staged,step));return;
                    }catch(IOException ex){post("全图 AI 临时输入不可用，保留预处理");}
                    finally{if(temp!=null)temp.delete();}
                }
                final Bitmap e=edited;edited=null;
                final String summary=auto?"自动完成 · "+engine.summary()+(engine.neuralScale>0?" · 未运行全图 AI":""):
                    (m==8?(guideUri==null?"单图精修":"参考辅助精修"):"模型执行")+"完成";
                runOnUiThread(()->finishEdited(e,step,summary));
            }catch(Exception|OutOfMemoryError|LinkageError e){failed(e);}
            finally{
                if(edited!=null&&edited!=input)edited.recycle();if(base!=input)base.recycle();
                activeThread=null;Thread.interrupted();
                if(dead){if(result!=null&&!result.isRecycled())result.recycle();if(original!=null&&!original.isRecycled())original.recycle();}
            }
        });
    }
    private void finishEdited(Bitmap e,int step,String summary){
        status.removeCallbacks(timer);
        if(dead||cancelled){e.recycle();if(!dead)failed(new InterruptedException());return;}
        Bitmap previous=result;result=e;steps=step;showOriginal=false;
        preview.setImageBitmap(e);preview.showSplit(original,e);
        if(previous!=null&&previous!=e)previous.recycle();
        dimensions.setText("当前结果 "+e.getWidth()+" × "+e.getHeight()+" · 已完成 "+steps+" 步 · 原片保留");
        if(backgroundWork!=null){backgroundWork.finish(true,summary);backgroundWork=null;}
        busy=false;processing=false;status.setText(summary+" · "+seconds()+" 秒。双击查看细节。");refresh();
    }
    private void releaseFull(){
        if(fullInput!=null){fullInput.delete();fullInput=null;}
        if(fullBase!=null){fullBase.recycle();fullBase=null;}
    }
    private Bitmap takeFullBase(){
        if(fullInput!=null){fullInput.delete();fullInput=null;}
        Bitmap b=fullBase;fullBase=null;return b;
    }
    private void beginFull(AutoEditor engine,Bitmap prepared,File staged,int step){
        if(dead||cancelled){prepared.recycle();staged.delete();if(!dead)failed(new InterruptedException());return;}
        fullBase=prepared;fullInput=staged;
        stage="正在启动全图 AI 独立处理进程";showStage();
        int w=prepared.getWidth(),h=prepared.getHeight(),scale=engine.neuralScale;
        fullJob=new FourXJob(this,worker,Uri.fromFile(staged),w,h,engine.neuralStrength,
            new com.flipyear.upscale.Selection[0],scale,false,
            engine.gentle?Upscaler.Model.GENTLE_PHOTO:Upscaler.Model.FAST_PHOTO,25,new FourXJob.Listener(){
            public void progress(String text,int done,int total){
                if(!dead&&!cancelled){stage="全图 AI · "+text;showStage();}
            }
            public void failed(String message){
                fullJob=null;Bitmap b=takeFullBase();
                if(b!=null)finishEdited(b,step,"全图 AI 未完成，已保留可用预处理 · "+message);
            }
            public void ready(File file,Bitmap visual,boolean cpu,int reused){
                fullJob=null;if(visual!=null)visual.recycle();
                if(dead||cancelled){file.delete();releaseFull();if(!dead)HdRepairActivity.this.failed(new InterruptedException());return;}
                // Move ownership out of the Activity before the worker reads the bitmap.
                // onDestroy can now cancel without recycling another thread's input.
                final Bitmap input=takeFullBase();
                post("全图 AI 完成，正在检查清晰度和纹理可信度…");
                worker.execute(()->{
                    activeThread=Thread.currentThread();Bitmap finalImage=null;Bitmap fallback=input;
                    try{
                        if(fallback==null)throw new IOException("预处理图已关闭");
                        BitmapFactory.Options opts=new BitmapFactory.Options();opts.inMutable=true;opts.inPreferredConfig=Bitmap.Config.ARGB_8888;
                        finalImage=BitmapFactory.decodeFile(file.getAbsolutePath(),opts);
                        if(finalImage==null||finalImage.getWidth()!=w*scale||finalImage.getHeight()!=h*scale)
                            throw new IOException("全图 AI 结果尺寸校验失败");
                        int[] originalPixels=new int[w*h];fallback.getPixels(originalPixels,0,w,0,0,w,h);
                        final Bitmap output=finalImage;
                        PhotoQuality.Report report=PhotoQuality.run(originalPixels,w,h,scale,
                            (y,row)->output.getPixels(row,0,w*scale,0,y,w*scale,1),
                            (y,row)->output.setPixels(row,0,w*scale,0,y,w*scale,1),
                            engine.gentle,engine.learnedStyle,this::qualityProgress,()->{
                                if(dead||cancelled||Thread.currentThread().isInterrupted())throw new InterruptedException("已停止");
                            });
                        Bitmap ready=finalImage;finalImage=null;
                        runOnUiThread(()->finishEdited(ready,step,"自动完成 · "+engine.summary()+" · 全图 "+scale+" 倍神经重建 · "+(cpu?"CPU":"GPU")+(reused>0?" · 续算 "+reused+" 块":"")+" · "+report.label()));
                    }catch(Exception|OutOfMemoryError e){
                        if(finalImage!=null)finalImage.recycle();finalImage=null;
                        if(fallback!=null){Bitmap b=fallback;fallback=null;runOnUiThread(()->finishEdited(b,step,"全图质量检查未完成，保留安全预处理"));}
                        else HdRepairActivity.this.failed(e);
                    }finally{
                        if(fallback!=null)fallback.recycle();
                        activeThread=null;Thread.interrupted();file.delete();
                        if(dead){if(original!=null&&!original.isRecycled())original.recycle();if(result!=null&&!result.isRecycled())result.recycle();}
                    }
                });
            }
            private void qualityProgress(String text){post(text);}
        }).withoutPreview();
        fullJob.start(false);
    }
    private void resetResult(){
        if(busy||result==null)return;
        Bitmap previous=result;result=null;steps=0;showOriginal=false;chain.setChecked(false);
        preview.showSplit(null,null);preview.setImageBitmap(original);previous.recycle();
        dimensions.setText("编辑预览 "+original.getWidth()+" × "+original.getHeight()+" · 原片保留");
        status.setText("已回到原片，未删除相册中的保存结果。");refresh();
    }
    private void toggle(){if(result==null)return;showOriginal=!showOriginal;if(showOriginal){preview.showSplit(null,null);preview.setImageBitmap(original);}else{preview.setImageBitmap(result);preview.showSplit(original,result);}}
    private void detail(float x,float y){
        if(busy||result==null){Toast.makeText(this,"先完成修复",Toast.LENGTH_SHORT).show();return;}
        DetailViewer.show(this,original,result,x,y);
    }
    private void export(Uri uri){
        if(busy||result==null)return;busy=true;status.setText("正在生成 PNG 副本…");refresh();Bitmap image=result;
        worker.execute(()->{
            File f=null;try{
                String token=UUID.randomUUID().toString();f=uri==null?AiUpscaleActivity.staged(this,token):File.createTempFile("hd-export",".png",getCacheDir());
                try(FileOutputStream output=new FileOutputStream(f)){if(!image.compress(Bitmap.CompressFormat.PNG,100,output))throw new IOException("PNG 编码失败");output.getFD().sync();}
                if(f.length()<=0||f.length()>AlbumArchive.MAX_VIDEO)throw new IOException("输出文件大小异常");
                if(uri==null){
                    File finalFile=f;f=null;runOnUiThread(()->{if(dead){finalFile.delete();return;}busy=false;setResult(RESULT_OK,new Intent().putExtra(AiUpscaleActivity.TOKEN,token).putExtra(AiUpscaleActivity.BOOK,book).putExtra(AiUpscaleActivity.DATE,date).putExtra(AiUpscaleActivity.NAME,"FlipYear-HD-"+System.currentTimeMillis()+".png"));finish();});
                }else{
                    OriginalBytes.Identity id;try(InputStream in=new FileInputStream(f);OutputStream out=getContentResolver().openOutputStream(uri,"wt")){if(out==null)throw new IOException("无法写入");id=OriginalBytes.transfer(in,out,AlbumArchive.MAX_VIDEO);}
                    try(InputStream check=getContentResolver().openInputStream(uri)){OriginalBytes.transfer(check,null,AlbumArchive.MAX_VIDEO).require(id.size,id.checksum);}
                    runOnUiThread(()->{if(dead)return;busy=false;status.setText("PNG 副本已保存并通过字节校验。");refresh();});
                }
            }catch(Exception|OutOfMemoryError e){failed(e);}finally{if(f!=null)f.delete();}
        });
    }
    @Override protected void onActivityResult(int req,int code,Intent data){super.onActivityResult(req,code,data);if(code!=RESULT_OK||data==null)return;
        if(req==746){setResult(RESULT_OK,data);finish();return;}
        if(req==LEARN_ONLY||req==LEARN_PAIR){
            java.util.List<Uri> list=new ArrayList<>();
            if(data.getClipData()!=null&&req==LEARN_ONLY){
                android.content.ClipData clips=data.getClipData();
                for(int k=0;k<Math.min(StyleModel.LIMIT,clips.getItemCount());k++){Uri u=clips.getItemAt(k).getUri();if(u!=null)list.add(u);}
            }else if(data.getData()!=null)list.add(data.getData());
            if(!list.isEmpty())learnFrom(list,req==LEARN_PAIR);return;
        }
        if(data.getData()==null)return;
        if(req==LEARN_SAVE||req==LEARN_LOAD){styleBackup(data.getData(),req==LEARN_LOAD);return;}
        if(req==REFERENCE){reference=data.getData();refresh();}else if(req==IMPORT)importModels(data.getData());else if(req==EXPORT)export(data.getData());}
    @Override public void onBackPressed(){if(processing&&backgroundWork!=null){new AlertDialog.Builder(this).setMessage("精修可以继续在后台运行。").setNegativeButton("后台继续",(d,w)->moveTaskToBack(true)).setNeutralButton("留在这里",null).setPositiveButton("停止",(d,w)->stopProcessing()).show();return;}if(busy){Toast.makeText(this,"请先等待或停止当前修复。",Toast.LENGTH_SHORT).show();return;}super.onBackPressed();}
    @Override protected void onDestroy(){if(backgroundWork!=null){backgroundWork.finish(false,null);backgroundWork=null;}dead=true;status.removeCallbacks(timer);cancelled=true;if(fullJob!=null){fullJob.stop();fullJob=null;releaseFull();busy=false;}else if(fullBase!=null){releaseFull();}Thread t=activeThread;if(t!=null)t.interrupt();worker.shutdown();if(!busy){if(result!=null)result.recycle();if(original!=null)original.recycle();}super.onDestroy();}
}
