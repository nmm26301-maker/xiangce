package com.flipyear.album;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import com.flipyear.upscale.Upscaler;
import com.flipyear.upscale.AutoRetouch;
import com.flipyear.upscale.Selection;
import java.io.*;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Local AI photo editor. Never writes to the input URI. */
public final class AiUpscaleActivity extends Activity {
    static final int REQUEST=222;
    static final String AUTO="autoRetouch";
    private Button quick,quickSave,studio,hdRepair;
    private LinearLayout styleRow;
    private final Button[] styles=new Button[7];
    private static final String[] styleLabels={"强效","智能","柔和","通透","重建","自然","精修"};
    private static final int[] styleModels={10,9,7,8,11,12,13};
    private Upscaler.Model rendered(){return streamedResult!=null?streamedResult.model:result!=null?result.model:null;}
    private static boolean scalable(Upscaler.Model m){return m==Upscaler.Model.RETOUCH_AI||m==Upscaler.Model.RETOUCH_FINE||m==Upscaler.Model.RETOUCH_HD;}
    private boolean hdResult(){return scalable(rendered());}
    private boolean cpuOnly(){return autoMode()&&selectedModel()!=Upscaler.Model.RETOUCH_HD&&selectedModel()!=Upscaler.Model.RETOUCH_AI;}
    private boolean hd(){return scalable(selectedModel());}
    private boolean fixedSize(){return autoMode()&&!hd();}
    private int currentStyle(){return rendered()==Upscaler.Model.RETOUCH_AI?6:rendered()==Upscaler.Model.RETOUCH_FINE?5:hdResult()?4:plan()==null||plan().strongStyle?0:plan().smartStyle?1:plan().vividStyle?3:2;}
    private TextView report,headingTitle;
    private boolean split;
    private static boolean retouch(Upscaler.Model m){return scalable(m)||m==Upscaler.Model.AUTO_RETOUCH||m==Upscaler.Model.RETOUCH_VIVID||m==Upscaler.Model.RETOUCH_SMART||m==Upscaler.Model.RETOUCH_STRONG;}
    private boolean autoMode(){return retouch(selectedModel());}
    private AutoRetouch plan(){return streamedResult!=null?streamedResult.adjustments:result!=null?result.adjustments:null;}
    static String adjustments(AutoRetouch p){
        if(p==null)return "";
        java.util.List<String> edits=new java.util.ArrayList<>();
        if(p.smartStyle||p.strongStyle){
            if(p.backlit)edits.add("逆光补偿");
            else if(p.lowLight)edits.add("暗光提亮");
            else if(p.exposure>3)edits.add("提亮中间调");
            else if(p.exposure< -3)edits.add("平衡曝光");
            if(p.denoise>0)edits.add("降噪");
            if(p.strongStyle&&p.contrast>0)edits.add("增强层次");
            if(p.recovery>=25)edits.add("轻度去模糊");
            else if(p.clarity>0)edits.add("增强细节");
            if(p.adjustsColor())edits.add("校正偏色");
            if(p.vibrance>0)edits.add("优化色彩");
            return edits.isEmpty()?"保留原有光色":android.text.TextUtils.join(" · ",edits);
        }
        if(p.exposure>0)edits.add("提亮");else if(p.exposure<0)edits.add("降低曝光");
        if(p.shadows>0)edits.add("提亮暗部");
        if(p.highlights>0)edits.add("压低高光");
        if(p.adjustsColor())edits.add("校正偏色");
        if(p.contrast>0)edits.add(p.vividStyle?"增强反差":"调整对比");
        if(p.vibrance>0)edits.add(p.vividStyle?"提升色彩":"自然增色");
        if(p.denoise>0)edits.add("降噪");
        if(p.clarity>0)edits.add("细节增强");
        return edits.isEmpty()?"保留原有色调":android.text.TextUtils.join(" · ",edits);
    }
    private void openSmart(){
        if(!loaded||working||saving)return;
        Intent i=new Intent(this,HdRepairActivity.class);
        i.putExtra(SOURCE,sourceId).putExtra(BOOK,target).putExtra(DATE,date).putExtra(NAME,name)
            .putExtra(AUTO,true).putExtra(HASH,hash).putExtra(BYTES,expectedBytes);
        startActivityForResult(i,HdRepairActivity.REQUEST);
    }
    private void autoStart(){
        if(!loaded||working||saving)return;
        if(selection.length==0&&plan()==null&&!autoMode()){openSmart();return;}
        runStyle(plan()!=null?currentStyle():selectedModel()==Upscaler.Model.AUTO_RETOUCH?2:selectedModel()==Upscaler.Model.RETOUCH_VIVID?3:selectedModel()==Upscaler.Model.RETOUCH_SMART?1:selectedModel()==Upscaler.Model.RETOUCH_STRONG?0:selectedModel()==Upscaler.Model.RETOUCH_HD?4:selectedModel()==Upscaler.Model.RETOUCH_FINE?5:6);
    }
    private void runStyle(int style){
        if(!loaded||working||saving)return;
        boolean keepScale=style>=4&&hd();
        model.setSelection(styleModels[style]);
        if(!keepScale)scale.setSelection(style>=4&&(long)width*height<=4_000_000L?1:0);
        if(!keepScale||style!=currentStyle())backend.setSelection(style==4||style==6?0:1);
        sourceMode.setSelection(2);
        updateEstimate();process();
    }
    private Button action(String name,boolean primary){
        Button v=button(name);v.setTextSize(14);v.setMinWidth(0);v.setMinimumWidth(0);v.setPadding(0,0,0,0);
        android.graphics.drawable.GradientDrawable bg=new android.graphics.drawable.GradientDrawable();
        bg.setCornerRadius(dp(11));bg.setColor(primary?0xff22634d:0xffe1ebe3);
        v.setTextColor(primary?0xffffffff:0xff20543f);v.setBackground(bg);v.setStateListAnimator(null);v.setElevation(0);return v;
    }
    static final String SOURCE="source", BOOK="book", DATE="date", NAME="name", HASH="hash", BYTES="bytes", TOKEN="token";
    private static final int EXPORT=323;
    private final ExecutorService worker=Executors.newSingleThreadExecutor(r->new Thread(r,"FlipYear-AI"));
    private volatile Thread activeThread;
    private volatile boolean cancel, destroyed;
    private boolean working, saving, loaded, showingResult;
    private PhotoWorkService.Handle backgroundWork;
    private Uri source;
    private String sourceId, target, date, name, hash;
    private long expectedBytes;
    private int width,height;
    private TextView status, dimensions, previewLabel;
    private Spinner model, scale, sourceMode, backend, noise;
    private Spinner deepScale;
    private LinearLayout deepField;
    private LinearLayout noiseField;
    private StrengthControl strength;
    private int resultStrength=100;
    private Selection[] selection=new Selection[0],resultSelection=selection;
    private SelectionDialog editor;
    private Button editArea;
    private boolean sameArea(){return java.util.Arrays.equals(selection,resultSelection);}
    private void chooseArea(Selection[] areas){
        selection=areas;
        int protectedCount=0;
        for(Selection area:areas)if(area.protect)protectedCount++;
        editArea.setText(areas.length==0?"增强范围 · 全图（可框选）":
            "增强 "+(areas.length-protectedCount)+" 处 · 保护 "+protectedCount+" 处（修改）");
        if(areas.length>0&&protectedCount==areas.length)editArea.setText("保护 "+protectedCount+" 处 · 其余增强（修改）");
        updateControls();
        status.setText(hasResult()&&!sameArea()?"选区已改变，请重新处理后再保存。":
            areas.length==0?"全图增强":"保护区优先。1 倍保留未增强区域的输入像素，放大时该区域仅插值。");
    }
    private Button start, stop, compare, saveAlbum, savePhone, detail;
    private DetailCompare detailDialog;
    private PixelZoom pixelZoom;
    private Button enlarge;
    private void openPixels(float x,float y,boolean edited){
        if(destroyed||!loaded||working||saving||(pixelZoom!=null&&pixelZoom.dialog.isShowing()))return;
        boolean output=edited&&hasResult();
        Uri uri=output&&streamedFile!=null?Uri.fromFile(streamedFile):source;
        pixelZoom=new PixelZoom(this,uri,output?afterPreview:beforePreview,output&&result!=null?result.bitmap:null,x,y,output);
    }
    private TrialDialog trialDialog;
    private Button trial,restoreSettings,clearCache;
    private android.content.SharedPreferences last;
    private File resumeDir(){return new File(getCacheDir(),"ai-single-resume");}
    private void remember(){
        android.content.SharedPreferences.Editor edit=last.edit().clear();
        edit.putInt("areas",selection.length);
        for(int i=0;i<selection.length;i++){
            String k="rect"+i+".";Selection a=selection[i];
            edit.putFloat(k+"l",a.left).putFloat(k+"t",a.top).putFloat(k+"r",a.right)
                .putFloat(k+"b",a.bottom).putBoolean(k+"protect",a.protect).putInt(k+"fade",a.feather);
        }
        edit.putString("source",sourceId).putInt("model",model.getSelectedItemPosition())
            .putInt("scale",scale.getSelectedItemPosition()).putInt("backend",backend.getSelectedItemPosition())
            .putInt("deepMode",deepScale==null?1:deepScale.getSelectedItemPosition()).putInt("noise",noise.getSelectedItemPosition()).putInt("strength",strength.value()).apply();
    }
    private void loadSettings(){
        if(!loaded||working||saving||!sourceId.equals(last.getString("source","")))return;
        model.setSelection(last.getInt("model",0));scale.setSelection(last.getInt("scale",0));
        backend.setSelection(last.getInt("backend",0));deepScale.setSelection(Math.max(0,Math.min(2,last.getInt("deepMode",last.contains("deep")?(last.getBoolean("deep",false)?2:0):1))));noise.setSelection(last.getInt("noise",1));strength.value(last.getInt("strength",100));sourceMode.setSelection(2);
        try{
            int n=last.getInt("areas",last.contains("l")?1:0);
            if(n<0||n>Selection.LIMIT)throw new IllegalArgumentException();
            Selection[] restored=new Selection[n];
            for(int i=0;i<n;i++){
                String k=last.contains("areas")?"rect"+i+".":"";
                restored[i]=new Selection(last.getFloat(k+"l",Float.NaN),last.getFloat(k+"t",Float.NaN),
                    last.getFloat(k+"r",Float.NaN),last.getFloat(k+"b",Float.NaN),last.getBoolean(k+"protect",false),last.getInt(k+"fade",12));
            }
            chooseArea(restored);
        }catch(IllegalArgumentException|ClassCastException bad){
            status.setText("选区记录不完整，请重新确认增强范围。");return;
        }
        updateEstimate();status.setText("参数已恢复。点开始高清化，自动检查可复用的区块。");
    }
    private RetouchView image;
    private ProgressBar progress;
    private Bitmap beforePreview, afterPreview;
    private Upscaler.Result result;
    private File exportFile, streamedFile;
    private static final class StreamInfo {
        final int width,height,scale;
        final Upscaler.Model model;
        final AutoRetouch adjustments;
        StreamInfo(int width,int height,int scale,Upscaler.Model model,AutoRetouch adjustments){
            this.width=width;this.height=height;this.scale=scale;this.model=model;this.adjustments=adjustments;
        }
    }
    private StreamInfo streamedResult;
    private FourXJob guarded;
    private boolean useFourX(){
        return selectedScale()>4||(!adapted()&&!autoMode()&&selectedModel()!=Upscaler.Model.PORTRAIT&&(streaming()||selectedScale()==4));
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        sourceId=getIntent().getStringExtra(SOURCE); target=safe(getIntent().getStringExtra(BOOK));
        date=safe(getIntent().getStringExtra(DATE)); name=safe(getIntent().getStringExtra(NAME));
        hash=safe(getIntent().getStringExtra(HASH)); expectedBytes=getIntent().getLongExtra(BYTES,0);
        if(target.length()>100)target="";
        getWindow().setStatusBarColor(0xfff7f5ef);
        getWindow().setNavigationBarColor(0xfff7f5ef);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        last=getSharedPreferences("ai-stream-options",0);
        buildUi();
        if(getIntent().getBooleanExtra("hugeDefault",false)){model.setSelection(0);scale.setSelection(3);sourceMode.setSelection(2);}
        try { source=OriginalMedia.photoUri(this,sourceId); }
        catch(Exception e){ status.setText(e.getMessage()); return; }
        loadSource();
    }

    private static String safe(String value){return value==null?"":value;}
    private int dp(float n){return (int)(n*getResources().getDisplayMetrics().density+.5f);}
    private TextView text(String value,int sp){
        TextView t=new TextView(this);t.setText(value);t.setTextSize(sp);t.setTextColor(0xff24362e);return t;
    }
    private Button button(String label){Button b=new Button(this);b.setText(label);b.setAllCaps(false);return b;}
    private void addField(LinearLayout root,String title,Spinner selector,String[] items){
        TextView t=text(title,13);t.setPadding(0,dp(12),0,dp(2));root.addView(t);
        ArrayAdapter<String> adapter=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,items);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);selector.setAdapter(adapter);
        root.addView(selector,new LinearLayout.LayoutParams(-1,dp(48)));
        selector.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){
            @Override public void onItemSelected(AdapterView<?> p,View v,int pos,long id){updateEstimate();}
            @Override public void onNothingSelected(AdapterView<?> p){}
        });
    }
    private void buildUi(){
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setPadding(dp(18),dp(12),dp(18),dp(22));root.setBackgroundColor(0xfff7f5ef);
        LinearLayout heading=new LinearLayout(this);heading.setGravity(Gravity.CENTER_VERTICAL);
        Button back=button("返回");back.setOnClickListener(v->onBackPressed());heading.addView(back,new LinearLayout.LayoutParams(dp(66),dp(48)));
        TextView title=text("AI 图片高清化",22);headingTitle=title;title.setTypeface(null,android.graphics.Typeface.BOLD);title.setPadding(dp(8),0,0,0);heading.addView(title);
        root.addView(heading);
        TextView note=text("本地处理 · 无需会员 · 原片不会被替换",13);root.addView(note);
        dimensions=text("正在读取尺寸…",14);dimensions.setPadding(0,dp(10),0,dp(8));root.addView(dimensions);
        previewLabel=text("原图预览",14);root.addView(previewLabel);
        image=new RetouchView(this);image.open=(x,y)->openPixels(x,y,showingResult);image.setScaleType(ImageView.ScaleType.FIT_CENTER);image.setBackgroundColor(0xffe7e7e0);
        root.addView(image,new LinearLayout.LayoutParams(-1,dp(285)));
        report=text("",14);report.setTextColor(0xff23634d);report.setPadding(0,dp(7),0,dp(7));
        report.setVisibility(View.GONE);root.addView(report);
        styleRow=new LinearLayout(this);styleRow.setPadding(0,0,0,dp(8));styleRow.setVisibility(View.GONE);
        for(int slotIndex=0;slotIndex<styles.length;slotIndex++){
            final int i=new int[]{6,5,2,1,3,0,4}[slotIndex],style=i;
            Button b=styles[i]=action(styleLabels[i],false);b.setOnClickListener(v->runStyle(style));
            b.setSingleLine();b.setPadding(dp(3),0,dp(3),0);
            LinearLayout.LayoutParams slot=new LinearLayout.LayoutParams(dp(52),dp(44),1);if(slotIndex!=0)slot.leftMargin=dp(4);
            styleRow.addView(b,slot);
        }
        HorizontalScrollView chooser=new HorizontalScrollView(this);
        chooser.setFillViewport(true);chooser.setHorizontalScrollBarEnabled(false);
        chooser.addView(styleRow);root.addView(chooser);
        LinearLayout fast=new LinearLayout(this);root.addView(fast);
        quick=action("AI 精修",true);quick.setEnabled(false);quick.setOnClickListener(v->{if(working)requestStop();else autoStart();});
        fast.addView(quick,new LinearLayout.LayoutParams(0,dp(46),1));
        compare=action("查看原图",false);compare.setEnabled(false);compare.setOnClickListener(v->{
            if(afterPreview==null)return;
            if(plan()!=null){
                if(split){split=false;showingResult=true;}
                else if(showingResult)showingResult=false;
                else{split=true;showingResult=true;}
            }else showingResult=!showingResult;
            refreshPreview();
        });
        LinearLayout.LayoutParams side=new LinearLayout.LayoutParams(0,dp(46),1);side.leftMargin=dp(6);
        fast.addView(compare,side);
        enlarge=action("高清放大",false);enlarge.setEnabled(false);
        enlarge.setOnClickListener(v->openPixels(.5f,.5f,true));
        fast.addView(enlarge,new LinearLayout.LayoutParams(side));
        quickSave=action("保存副本",true);quickSave.setVisibility(View.GONE);quickSave.setOnClickListener(v->saveToPhone());
        fast.addView(quickSave,new LinearLayout.LayoutParams(side));
        detail=button("局部放大对比");detail.setEnabled(false);detail.setOnClickListener(v->{
            if(!hasResult()||working||saving)return;
            Bitmap out=result==null?null:result.bitmap;
            detailDialog=new DetailCompare(this,worker,source,width,height,afterPreview,out,streamedFile,
                out==null?streamedResult.width:out.getWidth(),out==null?streamedResult.height:out.getHeight());
        });root.addView(detail);
        editArea=button("增强范围 · 全图（可框选）");editArea.setEnabled(false);
        editArea.setOnClickListener(v->{
            if(loaded&&!working&&!saving)editor=new SelectionDialog(this,beforePreview,selection,this::chooseArea);
        });
        root.addView(editArea);
        studio=button("更多 AI 修图 · 消除 / 人像 / 生成式 / 调色");studio.setEnabled(false);
        studio.setOnClickListener(v->{
            if(!loaded||working||saving)return;
            Intent i=new Intent(this,LocalAiStudioActivity.class);
            i.putExtra(SOURCE,sourceId).putExtra(BOOK,target).putExtra(DATE,date).putExtra(NAME,name);
            startActivityForResult(i,LocalAiStudioActivity.REQUEST);
        });root.addView(studio);
        hdRepair=button("自动修图 · 根据照片选择模型");hdRepair.setEnabled(false);
        hdRepair.setOnClickListener(v->openSmart());root.addView(hdRepair);
        model=new Spinner(this);scale=new Spinner(this);sourceMode=new Spinner(this);backend=new Spinner(this);
        addField(root,"处理模型",model,new String[]{"快速照片 · Real-ESRGAN v3","柔和降噪 · 保留更多纹理","精细照片 · Real-ESRGAN x4plus","动漫与插画","独立降噪 · FFDNet","人像细节 · 局部增强","自动选择 · 分析照片特征","自动修图 · 柔和","自动修图 · 通透","自动修图 · 智能","自动修图 · 强效","AI 重建 · 旧版精修","自然精修 · 柔和光色","AI 精修 · 原片细节恢复"});
        strength=new StrengthControl(this,100,value->{
            if(hasResult()&&!working&&!saving){
                boolean matches=value==resultStrength&&sameArea();
                status.setText(matches?"当前高清图强度 "+value+"%，可以另存。":"选区或强度已变更，请重新处理后再保存。");
                saveAlbum.setEnabled(matches&&!target.isEmpty());savePhone.setEnabled(matches);updateControls();
            }
        });
        strength.allow(false);root.addView(strength);
        root.addView(text("精修使用 AI 恢复全图细节，可能生成纹理。自然档处理更快。支持原尺寸至 20 倍。超高倍率按行输出，避免一次占用大内存。",13));
        addField(root,"输出倍率",scale,new String[]{"1 倍 · 同尺寸修复","2 倍","4 倍","8 倍","10 倍","12 倍","16 倍","20 倍"});
        deepField=new LinearLayout(this);deepField.setOrientation(LinearLayout.VERTICAL);deepField.setVisibility(View.GONE);root.addView(deepField);
        deepScale=new Spinner(this);addField(deepField,"超高倍率重建方式",deepScale,new String[]{
            "极速 · 4 倍 AI 后放大","智能 · 重点细纹二次 AI（推荐）","完整 · 全图二次 AI（最慢）"});
        deepScale.setSelection(1);
        noiseField=new LinearLayout(this);noiseField.setOrientation(LinearLayout.VERTICAL);
        noise=new Spinner(this);
        addField(noiseField,"降噪强度",noise,new String[]{"轻微 · 10","适中 · 25","较强 · 50","强 · 75"});
        noise.setSelection(1);noiseField.setVisibility(View.GONE);root.addView(noiseField);
        addField(root,"处理输入",sourceMode,new String[]{"原始像素（优先）","省内存模式（长边最多 1600 像素）","原始像素分块导出（支持续算）"});
        addField(root,"推理方式",backend,new String[]{"自动 · GPU 优先，失败后 CPU","CPU（兼容模式）"});
        status=text("准备中",14);status.setPadding(0,dp(12),0,dp(8));root.addView(status);
        progress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);progress.setMax(100);progress.setVisibility(View.GONE);
        root.addView(progress,new LinearLayout.LayoutParams(-1,dp(12)));
        root.addView(text("原始像素分块导出支持中断续算。用相同设置重试，可复用已完成的整行区块。",13));
        restoreSettings=button("恢复这张照片的上次参数");restoreSettings.setVisibility(View.GONE);
        restoreSettings.setOnClickListener(v->loadSettings());root.addView(restoreSettings);
        clearCache=button("清理单张续算缓存");clearCache.setVisibility(View.GONE);
        clearCache.setOnClickListener(v->new android.app.AlertDialog.Builder(this)
            .setMessage("清除所有单张处理的续算缓存和上次参数？原片和已保存的副本会保留。")
            .setNegativeButton("返回",null).setPositiveButton("清理",(d,w)->{
                last.edit().clear().apply();updateControls();
                worker.execute(()->{
                    int count=LargeScaleRenderer.clear(new File(getCacheDir(),"huge-ai-bases"))+Upscaler.clearResumeCache(resumeDir())
                        +Upscaler.clearResumeCache(new File(getCacheDir(),"ai-4x-cpu"))
                        +Upscaler.clearResumeCache(new File(getCacheDir(),"ai-4x-gpu"));
                    runOnUiThread(()->{if(!destroyed&&!working){updateControls();status.setText("已清除上次参数和 "+count+" 份续算缓存。");}});
                });
            }).show());root.addView(clearCache);
        trial=button("先试一小块");trial.setEnabled(false);trial.setOnClickListener(v->trial());root.addView(trial);
        LinearLayout controls=new LinearLayout(this);
        start=button("开始高清化");start.setEnabled(false);start.setOnClickListener(v->process());
        stop=button("停止");stop.setEnabled(false);stop.setOnClickListener(v->requestStop());
        controls.addView(start,new LinearLayout.LayoutParams(0,dp(52),2));controls.addView(stop,new LinearLayout.LayoutParams(0,dp(52),1));root.addView(controls);
        saveAlbum=button(target.isEmpty()?"保存至 FlipYear 相册（当前无目标）":"保存为相册新照片");
        saveAlbum.setEnabled(false);saveAlbum.setOnClickListener(v->saveToAlbum());root.addView(saveAlbum);
        savePhone=button("另存 PNG 到手机");savePhone.setEnabled(false);savePhone.setOnClickListener(v->saveToPhone());root.addView(savePhone);
        TextView footer=text("AI 会推测缺失纹理。动态照片仅生成静态副本。用于文物和证据图片时请保留原始文件。",12);footer.setPadding(0,dp(8),0,0);root.addView(footer);
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);scroll.addView(root);setContentView(scroll);
    }

    private void loadSource(){
        worker.execute(()->{
            Bitmap preview=null;
            try {
                if(AlbumArchive.photoId(sourceId)&&expectedBytes>0&&!hash.isEmpty()) OriginalBytes.verify(CustomMedia.file(this,sourceId),expectedBytes,hash);
                BitmapFactory.Options bounds=bounds();
                int orientation=orientation();
                boolean swap=orientation>=5&&orientation<=8;
                final int w=swap?bounds.outHeight:bounds.outWidth,h=swap?bounds.outWidth:bounds.outHeight;
                preview=PhotoDecoder.decode(getContentResolver(),source,1000);
                final Bitmap ready=preview;preview=null;
                runOnUiThread(()->{if(destroyed){ready.recycle();return;}width=w;height=h;beforePreview=ready;loaded=true;status.setText("可以开始处理。");refreshPreview();updateEstimate();updateControls();if(getIntent().getBooleanExtra(AUTO,false))autoStart();});
            } catch(Exception | OutOfMemoryError e){runOnUiThread(()->{if(!destroyed)status.setText("无法读取原照片："+message(e));});}
            finally{if(preview!=null)preview.recycle();}
        });
    }
    private BitmapFactory.Options bounds() throws IOException{
        BitmapFactory.Options b=new BitmapFactory.Options();b.inJustDecodeBounds=true;
        try(InputStream in=getContentResolver().openInputStream(source)){BitmapFactory.decodeStream(in,null,b);}
        if(b.outWidth<=0||b.outHeight<=0)throw new IOException("原文件尺寸不可用");
        return b;
    }
    private int orientation(){
        try(InputStream in=getContentResolver().openInputStream(source)){return new ExifInterface(in).getAttributeInt(ExifInterface.TAG_ORIENTATION,ExifInterface.ORIENTATION_NORMAL);}
        catch(Exception e){return ExifInterface.ORIENTATION_NORMAL;}
    }
    private int selectedScale(){if(fixedSize()||selectedModel()==Upscaler.Model.DENOISE)return 1;int i=scale==null?0:scale.getSelectedItemPosition();return LargeScaleRenderer.SCALES[Math.max(0,Math.min(i,LargeScaleRenderer.SCALES.length-1))];}
    private boolean streaming(){return sourceMode!=null&&sourceMode.getSelectedItemPosition()==2;}
    private boolean hasResult(){return result!=null||streamedResult!=null;}
    private boolean adapted(){return sourceMode!=null&&sourceMode.getSelectedItemPosition()==1;}
    private void updateEstimate(){
        if(model!=null&&noiseField!=null&&scale!=null){
            boolean denoise=selectedModel()==Upscaler.Model.DENOISE;
            noiseField.setVisibility(denoise?View.VISIBLE:View.GONE);
            if((denoise||fixedSize())&&scale.getSelectedItemPosition()!=0)scale.setSelection(0);
            scale.setEnabled(loaded&&!working&&!saving&&!denoise&&!fixedSize());
            if(cpuOnly()&&backend!=null&&backend.getSelectedItemPosition()!=1)backend.setSelection(1);
            if(backend!=null)backend.setEnabled(loaded&&!working&&!saving&&!cpuOnly());
            headingTitle.setText(autoMode()?modelName(selectedModel()):"AI 图片高清化");
            if(start!=null)start.setText(autoMode()?"开始修图":"开始高清化");
        }
        if(!loaded||dimensions==null||scale==null||sourceMode==null)return;
        int factor=selectedScale();
        if(trial!=null)trial.setText(factor>4?"先试一小块 · 4 倍":"先试一小块");
        if(deepScale!=null){deepField.setVisibility(factor>4?View.VISIBLE:View.GONE);deepScale.setEnabled(!working&&!saving&&selection.length==0);}
        double ratio=adapted()&&factor<=4?Math.min(1d,1600d/Math.max(width,height)):1d;
        long iw=Math.max(1,Math.round(width*ratio)),ih=Math.max(1,Math.round(height*ratio)),ow=iw*factor,oh=ih*factor;
        if(factor>4){
            dimensions.setText("原图 "+width+" × "+height+"   →   "+ow+" × "+oh+
                (LargeScaleRenderer.fits(width,height,factor)?(deepScale.getSelectedItemPosition()>0&&selection.length==0?(deepScale.getSelectedItemPosition()==1?" · 智能细纹二次 AI":" · 完整二次 AI"):" · 4 倍 AI 后精确放大"):" · 超过分块安全上限"));
            return;
        }
        dimensions.setText("原图 "+width+" × "+height+"   →   预计 "+ow+" × "+oh+(useFourX()?(guardFits(factor)?" · 独立进程分块":"（超过安全上限，请选较小倍率或省内存模式）"):ow*oh>(streaming()?64_000_000L:32_000_000L)?"（超过安全上限，请降低倍率）":""));
    }
    private Bitmap decodeFull(int factor) throws IOException{
        BitmapFactory.Options b=bounds();
        long pixels=(long)b.outWidth*b.outHeight;
        long outputPixels=pixels*factor*factor;
        long available=Runtime.getRuntime().maxMemory()-(Runtime.getRuntime().totalMemory()-Runtime.getRuntime().freeMemory());
        if(outputPixels>32_000_000L||((pixels*8+outputPixels*4+16L*1024*1024)>available*3/4))
            throw new IOException("原始尺寸超出安全内存预算，请选择较小倍率或省内存模式");
        b.inJustDecodeBounds=false;b.inPreferredConfig=Bitmap.Config.ARGB_8888;b.inScaled=false;
        Bitmap bitmap;
        try(InputStream in=getContentResolver().openInputStream(source)){bitmap=BitmapFactory.decodeStream(in,null,b);}
        if(bitmap==null)throw new IOException("无法解码原照片");
        try{
            Matrix m=new Matrix();
            switch(orientation()){
                case ExifInterface.ORIENTATION_FLIP_HORIZONTAL:m.setScale(-1,1);break;
                case ExifInterface.ORIENTATION_ROTATE_180:m.setRotate(180);break;
                case ExifInterface.ORIENTATION_FLIP_VERTICAL:m.setScale(1,-1);break;
                case ExifInterface.ORIENTATION_TRANSPOSE:m.setRotate(90);m.postScale(-1,1);break;
                case ExifInterface.ORIENTATION_ROTATE_90:m.setRotate(90);break;
                case ExifInterface.ORIENTATION_TRANSVERSE:m.setRotate(270);m.postScale(-1,1);break;
                case ExifInterface.ORIENTATION_ROTATE_270:m.setRotate(270);break;
            }
            if(!m.isIdentity()){
                Bitmap next=Bitmap.createBitmap(bitmap,0,0,bitmap.getWidth(),bitmap.getHeight(),m,true);
                if(next!=bitmap)bitmap.recycle();bitmap=next;
            }
            return bitmap;
        }catch(RuntimeException|OutOfMemoryError e){bitmap.recycle();throw e;}
    }
    private Upscaler.Model selectedModel(){
        switch(model==null?-1:model.getSelectedItemPosition()){
            case 1:return Upscaler.Model.GENTLE_PHOTO;
            case 2:return Upscaler.Model.PHOTO;
            case 3:return Upscaler.Model.ANIME;
            case 4:return Upscaler.Model.DENOISE;
            case 5:return Upscaler.Model.PORTRAIT;
            case 6:return Upscaler.Model.AUTO_SELECT;
            case 7:return Upscaler.Model.AUTO_RETOUCH;
            case 8:return Upscaler.Model.RETOUCH_VIVID;
            case 9:return Upscaler.Model.RETOUCH_SMART;
            case 10:return Upscaler.Model.RETOUCH_STRONG;
            case 11:return Upscaler.Model.RETOUCH_HD;
            case 12:return Upscaler.Model.RETOUCH_FINE;
            case 13:return Upscaler.Model.RETOUCH_AI;
            default:return Upscaler.Model.FAST_PHOTO;
        }
    }
    static String modelName(Upscaler.Model m){
        switch(m){
            case FAST_PHOTO:return "快速照片";case GENTLE_PHOTO:return "柔和修复";
            case ANIME:return "动漫插画";case DENOISE:return "独立降噪";case PORTRAIT:return "人像细节";
            case RETOUCH_AI:return "AI 精修";case RETOUCH_FINE:return "自然精修";case RETOUCH_HD:return "AI 重建";case AUTO_RETOUCH:return "自动修图 · 柔和";case RETOUCH_VIVID:return "自动修图 · 通透";case RETOUCH_SMART:return "自动修图 · 智能";case RETOUCH_STRONG:return "自动修图 · 强效";case PHOTO:return "精细照片";default:return "自动选择";
        }
    }
    private void trial(){
        if(!loaded||working||saving)return;
        if(selectedModel()==Upscaler.Model.PORTRAIT||adapted()){
            status.setText("局部试算需要原始像素，且不支持整图人脸检测。请换用原始像素和其他模型。");return;
        }
        int sigma=selectedModel()==Upscaler.Model.DENOISE?new int[]{10,25,50,75}[Math.max(0,noise.getSelectedItemPosition())]:25;
        Upscaler.Options options=new Upscaler.Options(selectedScale()>4?Upscaler.Model.FAST_PHOTO:selectedModel(),backend.getSelectedItemPosition()==1?
            Upscaler.Backend.CPU:Upscaler.Backend.AUTO,Math.min(4,selectedScale()),streaming()?96:64,4,64_000_000L,sigma).withStrength(strength.value()).withSelections(selection);
        trialDialog=new TrialDialog(this,worker,source,beforePreview,options,strength::value,()->{
            if(!destroyed)process();
        });
    }
    private boolean guardFits(int factor){return factor>4?LargeScaleRenderer.fits(width,height,factor):width>0&&height>0&&(long)width*factor<=32768&&(long)height*factor<=32768&&(long)width*height*factor*factor<=64_000_000L;}
    private void process(){
        if(!loaded||working||saving)return;
        final int factor=selectedScale();final boolean reduced=adapted(),streaming=streaming();
        final Upscaler.Model selected=factor>4?Upscaler.Model.FAST_PHOTO:selectedModel();
        if(factor<=4&&streaming&&selected==Upscaler.Model.PORTRAIT){status.setText("人像模式需要整图检测，请选择原始像素或省内存模式。");return;}
        final int sigma=selected==Upscaler.Model.DENOISE?new int[]{10,25,50,75}[Math.max(0,noise.getSelectedItemPosition())]:25;
        final Upscaler.Backend use=backend.getSelectedItemPosition()==1?Upscaler.Backend.CPU:Upscaler.Backend.AUTO;
        if(factor>4&&!LargeScaleRenderer.fits(width,height,factor)){
            status.setText("超出安全上限（最长边 32768，6.4 亿像素）。请降低倍率或裁剪后重试。");return;
        }
        if(useFourX()&&!guardFits(factor)){
            status.setText("原图 "+width+" × "+height+"，超出分块上限。请选较小倍率或省内存模式。");
            return;
        }
        final int amount=strength.value();resultStrength=amount;
        final Selection[] area=selection;resultSelection=area;
        backgroundWork=PhotoWorkService.start(this,"FlipYear · AI 高清化",this::requestStop,status,progress);
        if(backgroundWork==null)return;
        clearResult();working=true;cancel=false;progress.setVisibility(View.VISIBLE);progress.setIndeterminate(true);
        status.setText("正在读取原图…");updateControls();
        if(useFourX()){
            remember();
            final int deepMode=factor>4&&area.length==0&&amount>0?deepScale.getSelectedItemPosition():0;
            guarded=new FourXJob(this,worker,source,width,height,amount,area,factor,deepMode>0,selected,sigma,new FourXJob.Listener(){
                @Override public void progress(String text,int done,int total){
                    if(destroyed||cancel||!working)return;
                    status.setText(text);
                    progress.setIndeterminate(total<=0);
                    if(total>0)progress.setProgress((int)(100L*done/total));
                }
                @Override public void failed(String text){
                    guarded=null;if(!destroyed)finishWork(text);
                }
                @Override public void ready(File png,Bitmap visual,boolean cpu,int reused){
                    guarded=null;
                    if(destroyed||cancel){png.delete();visual.recycle();return;}
                    streamedResult=new StreamInfo(width*factor,height*factor,factor,selected,null);
                    streamedFile=png;afterPreview=visual;split=false;showingResult=true;
                    refreshPreview();last.edit().clear().apply();
                    finishWork(factor+" 倍完成 · "+(factor>4?(deepMode==1?"智能二次 AI 分块":deepMode==2?"完整二次 AI 分块":"4 倍 AI 后放大"):cpu?"CPU":"GPU")+" · "+(width*factor)+" × "+(height*factor)
                        +(reused>0?" · 已续算 "+reused+" 块":"")+"，可另存 PNG。");
                }
            });
            guarded.smartDeep(deepMode==1).start(use==Upscaler.Backend.CPU);return;
        }
        if(streaming){remember();processStream(selected,use,factor,sigma,amount,area);return;}
        worker.execute(()->{
            Bitmap input=null,preview=null;Upscaler.Result enhanced=null;
            activeThread=Thread.currentThread();
            try{
                if(cancel)throw new CancellationException();
                input=reduced?PhotoDecoder.decode(getContentResolver(),source,1600):decodeFull(factor);
                if(cancel)throw new CancellationException();
                try(Upscaler sdk=new Upscaler(this)){
                    runOnUiThread(()->{if(!destroyed&&working&&!cancel)status.setText("已读取原图，正在加载模型 · "+(use==Upscaler.Backend.CPU?"CPU":"GPU 优先"));});
                    enhanced=sdk.enhance(input,new Upscaler.Options(selected,use,factor,scalable(selected)?160:64,4,32_000_000L,sigma).withStrength(amount).withSelections(area),(done,total,actual)->{
                        if(cancel)throw new CancellationException();
                        if(done<=4||done==total||done%4==0)runOnUiThread(()->{
                            if(destroyed||!working||cancel)return;
                            progress.setIndeterminate(false);progress.setProgress((int)(100L*done/total));if(retouch(selected))report.setText((scalable(selected)?"正在精修 · ":"自动修图中 · ")+(100L*done/total)+"%");
                            status.setText((actual==Upscaler.Backend.VULKAN?"GPU":"CPU")+" 正在处理 "+done+" / "+total+" 个区块");
                        });
                    });
                }
                if(cancel)throw new CancellationException();
                preview=preview(enhanced.bitmap);
                final Upscaler.Result ready=enhanced;final Bitmap visual=preview;enhanced=null;preview=null;
                runOnUiThread(()->{
                    if(destroyed||cancel){if(visual!=ready.bitmap)visual.recycle();ready.bitmap.recycle();if(!destroyed)finishWork("已停止，原片未改变。");return;}
                    result=ready;afterPreview=visual;split=ready.adjustments!=null;showingResult=true;refreshPreview();
                    finishWork("处理完成 · 强度 "+amount+"% · "+modelName(ready.model)+" · "+ready.bitmap.getWidth()+" × "+ready.bitmap.getHeight()+" · "+(ready.backend==Upscaler.Backend.VULKAN?"GPU":"CPU")+(ready.model==Upscaler.Model.PORTRAIT?" · 局部增强 "+ready.facesEnhanced+" 张人脸":"") +"。请确认画面后另存。");
                });
            }catch(CancellationException e){runOnUiThread(()->{if(!destroyed)finishWork("已停止，原片未改变。");});}
            catch(Exception|OutOfMemoryError|LinkageError e){runOnUiThread(()->{if(!destroyed)finishWork("处理未完成："+message(e));});}
            finally{activeThread=null;Thread.interrupted();if(input!=null)input.recycle();if(preview!=null&&(enhanced==null||preview!=enhanced.bitmap))preview.recycle();if(enhanced!=null)enhanced.bitmap.recycle();}
        });
    }
    private void processStream(Upscaler.Model selected,Upscaler.Backend backend,int factor,int sigma,int amount,Selection[] area){
        worker.execute(()->{
            File file=null;Bitmap visual=null;activeThread=Thread.currentThread();
            try{
                file=staged(this,UUID.randomUUID().toString());
                Upscaler.StreamResult r;
                try(Upscaler sdk=new Upscaler(this)){
                    runOnUiThread(()->{if(!destroyed&&working&&!cancel)status.setText("加载模型并检查分块缓存…");});
                    r=sdk.enhanceToPngResumable(getContentResolver(),source,file,resumeDir(),new Upscaler.Options(selected,backend,factor,scalable(selected)?160:96,4,64_000_000L,sigma).withStrength(amount).withSelections(area),(done,total,actual)->{
                        if(cancel)throw new CancellationException();
                        if(done<=4||done==total||done%4==0)runOnUiThread(()->{
                            if(destroyed||!working||cancel)return;progress.setIndeterminate(false);progress.setProgress((int)(100L*done/total));if(retouch(selected))report.setText((scalable(selected)?"正在精修 · ":"自动修图中 · ")+(100L*done/total)+"%");
                            status.setText("原像素分块 "+done+" / "+total+" · "+actual);
                        });
                    });
                }
                if(cancel)throw new CancellationException();
                if(file.length()<=0||file.length()>LargePng.LIMIT)throw new IOException("高清 PNG 超出安全容量");
                BitmapFactory.Options o=new BitmapFactory.Options();o.inSampleSize=1;
                while(Math.max(r.width,r.height)/o.inSampleSize>1200)o.inSampleSize*=2;
                visual=BitmapFactory.decodeFile(file.getAbsolutePath(),o);
                if(visual==null)throw new IOException("无法读取高清预览");
                final File ready=file;final Bitmap pv=visual;file=null;visual=null;
                runOnUiThread(()->{
                    if(destroyed||cancel){ready.delete();pv.recycle();if(!destroyed)finishWork("已停止。用相同参数重试可复用缓存中完整的区块行。");return;}
                    streamedFile=ready;streamedResult=new StreamInfo(r.width,r.height,r.scale,r.model,r.adjustments);afterPreview=pv;split=r.adjustments!=null;showingResult=true;refreshPreview();
                    last.edit().clear().apply();
                    finishWork("原像素分块完成 · 强度 "+amount+"%"+(r.reusedTiles>0?" · 已复用 "+r.reusedTiles+" 个区块":"")+" · "+modelName(r.model)+" · "+r.width+" × "+r.height+" · "+r.backend+"，请确认后另存。");
                });
            }catch(CancellationException stopped){runOnUiThread(()->{if(!destroyed)finishWork("已停止。用相同参数重试可复用缓存中完整的区块行。");});}
            catch(Exception|OutOfMemoryError|LinkageError e){runOnUiThread(()->{if(!destroyed)finishWork("分块处理未完成："+message(e));});}
            finally{activeThread=null;Thread.interrupted();if(file!=null)file.delete();if(visual!=null)visual.recycle();}
        });
    }
    private static Bitmap preview(Bitmap input){
        float ratio=Math.min(1f,1000f/Math.max(input.getWidth(),input.getHeight()));
        return ratio==1f?input:Bitmap.createScaledBitmap(input,Math.max(1,Math.round(input.getWidth()*ratio)),Math.max(1,Math.round(input.getHeight()*ratio)),true);
    }
    private void requestStop(){
        cancel=true;
        if(guarded!=null){
            guarded.stop();guarded=null;
            finishWork("已停止，原片未改变。相同设置可复用已完成的区块行。");return;
        }
        quick.setEnabled(false);Thread t=activeThread;if(t!=null)t.interrupt();stop.setEnabled(false);status.setText("正在停止，当前区块结束后生效…");}
    private void finishWork(String msg){if(backgroundWork!=null){backgroundWork.finish(hasResult()&&!cancel,msg);backgroundWork=null;}working=false;progress.setVisibility(View.GONE);status.setText(msg);updateControls();}
    private static String message(Throwable e){String s=e.getMessage();return s==null?e.getClass().getSimpleName():s;}
    private void updateControls(){
        boolean idle=loaded&&!working&&!saving;
        restoreSettings.setVisibility(idle&&sourceId!=null&&sourceId.equals(last.getString("source",""))?View.VISIBLE:View.GONE);
        String[] partial=idle?resumeDir().list():null;
        if(idle&&(partial==null||partial.length==0))partial=new File(getCacheDir(),"ai-4x-cpu").list();
        if(idle&&(partial==null||partial.length==0))partial=new File(getCacheDir(),"ai-4x-gpu").list();
        if(idle&&(partial==null||partial.length==0))partial=new File(getCacheDir(),"huge-ai-bases").list();
        if(deepScale!=null)deepScale.setEnabled(idle&&selection.length==0);
        clearCache.setVisibility(idle&&(last.contains("source")||(partial!=null&&partial.length>0))?View.VISIBLE:View.GONE);
        editArea.setEnabled(idle);studio.setEnabled(idle);hdRepair.setEnabled(idle);strength.allow(idle);boolean current=resultStrength==strength.value()&&sameArea();
        trial.setEnabled(idle);start.setEnabled(idle);stop.setEnabled(working&&!cancel);model.setEnabled(idle);scale.setEnabled(idle&&selectedModel()!=Upscaler.Model.DENOISE&&!fixedSize());noise.setEnabled(idle);sourceMode.setEnabled(idle);backend.setEnabled(idle&&!cpuOnly());
        styleRow.setVisibility(plan()!=null?View.VISIBLE:View.GONE);
        if(plan()!=null)for(int i=0;i<styles.length;i++){
            boolean active=currentStyle()==i;
            Button b=styles[i];b.setSelected(active);b.setEnabled(idle&&(!active||!current));
            b.setTextColor(active?0xffffffff:0xff20543f);
            ((android.graphics.drawable.GradientDrawable)b.getBackground()).setColor(active?0xff22634d:0xffe1ebe3);
        }
        quick.setVisibility(plan()!=null&&current?View.GONE:View.VISIBLE);
        quick.setText(working?"停止":plan()==null?(autoMode()?"开始修图":selection.length==0?"自动修图":"选区精修"):"重新修图");quick.setEnabled(idle||(working&&!cancel));
        quickSave.setVisibility(plan()!=null?View.VISIBLE:View.GONE);quickSave.setEnabled(idle&&current&&hasResult());quickSave.setAlpha(quickSave.isEnabled()?1:.45f);
        report.setVisibility((working&&autoMode())||plan()!=null||(getIntent().getBooleanExtra(AUTO,false)&&!working&&!hasResult())?View.VISIBLE:View.GONE);
        if(working&&autoMode())report.setText(cancel?"正在停止…":selectedModel()==Upscaler.Model.RETOUCH_FINE?"正在调整光色、细化纹理…":hd()?"正在重建纹理，可能需要几分钟":"正在分析明暗、色彩和噪点…");
        else if(saving)report.setText("正在另存副本…");
        else if(plan()!=null)report.setText(!current?"选区或强度已变化，请重新修图":resultStrength==0?"强度为 0，保留原图":hdResult()?((resultSelection.length==0?"全图":"选区")+(rendered()==Upscaler.Model.RETOUCH_AI?"AI 精修":rendered()==Upscaler.Model.RETOUCH_FINE?"精修":"重建")+" · "+(streamedResult!=null?streamedResult.scale:result.scale)+" 倍 · "+(rendered()==Upscaler.Model.RETOUCH_AI?"原片校色 · AI 细节恢复":rendered()==Upscaler.Model.RETOUCH_FINE?"柔和光色 · 细化纹理":adjustments(plan()))):adjustments(plan()));
        else report.setText(status.getText());
        enlarge.setEnabled(idle);enlarge.setVisibility(plan()!=null&&!current?View.GONE:View.VISIBLE);
        detail.setEnabled(idle&&hasResult());compare.setEnabled(afterPreview!=null&&!working&&!saving);saveAlbum.setEnabled(idle&&current&&hasResult()&&!target.isEmpty()&&(streamedFile==null||streamedFile.length()<=AlbumArchive.MAX_VIDEO));savePhone.setEnabled(idle&&current&&hasResult());
    }
    private void refreshPreview(){
        image.showSplit(split?beforePreview:null,split?afterPreview:null);
        image.setImageBitmap(showingResult&&afterPreview!=null?afterPreview:beforePreview);
        previewLabel.setText(split?("原图与"+styleLabels[currentStyle()]+" · 拖动对比，双击放大"):showingResult&&afterPreview!=null?(plan()!=null?"修图效果":"高清图预览"):"原图预览");
        compare.setText(split?"查看效果":showingResult?"查看原图":plan()!=null?"滑动对比":"查看高清图");
    }
    private void clearResult(){
        split=false;image.showSplit(null,null);image.setImageBitmap(beforePreview);showingResult=false;
        if(afterPreview!=null&&(result==null||afterPreview!=result.bitmap))afterPreview.recycle();afterPreview=null;
        if(result!=null)result.bitmap.recycle();result=null;
        if(streamedFile!=null)streamedFile.delete();streamedFile=null;streamedResult=null;refreshPreview();
    }

    private String outputName(){
        String stem=name.replaceAll("[\\\\/:*?\"<>|\\x00-\\x1f]","_");
        int dot=stem.lastIndexOf('.');if(dot>0)stem=stem.substring(0,dot);
        if(stem.length()>80)stem=stem.substring(0,80);
        return (stem.isEmpty()?"FlipYear":stem)+(plan()!=null?"_Retouch_":"_AI_")+(result!=null?result.scale:streamedResult.scale)+"x_"+new SimpleDateFormat("yyyyMMdd_HHmmss",Locale.US).format(new Date())+".png";
    }
    static File staged(android.content.Context owner,String token) throws IOException{
        if(token==null||!token.matches("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}"))throw new IOException("高清副本编号无效");
        File dir=new File(owner.getCacheDir(),"ai-upscale-results");if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException("无法创建高清副本目录");
        return new File(dir,token+".png");
    }
    private File writeStaged(Upscaler.Result r,String token)throws IOException{
        File file=staged(this,token);
        try{
            if(!file.createNewFile())throw new IOException("高清副本重复");
            try(FileOutputStream out=new FileOutputStream(file)){
                if(r!=null)r.writePng(out);
                else if(streamedFile!=null)try(InputStream in=new FileInputStream(streamedFile)){OriginalBytes.transfer(in,out,LargePng.LIMIT);}
                else throw new IOException("没有可保存结果");
                out.getFD().sync();
            }
            if(file.length()<=0||file.length()>LargePng.LIMIT)throw new IOException("高清 PNG 文件超出安全容量");
            return file;
        }catch(IOException|RuntimeException|OutOfMemoryError e){file.delete();throw e;}
    }
    private void saveToAlbum(){
        if(!hasResult()||saving||working||target.isEmpty())return;
        if(streamedFile!=null&&streamedFile.length()>AlbumArchive.MAX_VIDEO){status.setText("超过相册单张容量，请另存到手机");return;}
        final Upscaler.Result r=result;final String title=outputName();saving=true;updateControls();status.setText("正在生成独立 PNG 副本…");
        worker.execute(()->{
            String token=UUID.randomUUID().toString();File f=null;
            try{
                f=writeStaged(r,token);final File saved=f;f=null;
                runOnUiThread(()->{
                    if(destroyed){saved.delete();return;}
                    saving=false;clearResult();
                    setResult(RESULT_OK,new Intent().putExtra(TOKEN,token).putExtra(BOOK,target).putExtra(DATE,date).putExtra(NAME,title));
                    finish();
                });
            }catch(Exception|OutOfMemoryError e){runOnUiThread(()->{if(!destroyed){saving=false;status.setText("未保存："+message(e));updateControls();}});}
            finally{if(f!=null)f.delete();}
        });
    }
    private void saveToPhone(){
        if(!hasResult()||saving||working)return;
        final Upscaler.Result r=result;final String title=outputName();saving=true;updateControls();status.setText("正在生成独立 PNG 副本…");
        worker.execute(()->{
            File f=null;Uri destination=null;boolean borrowed=false;
            try{
                if(Build.VERSION.SDK_INT>=29&&streamedFile!=null){f=streamedFile;borrowed=true;}
                else f=writeStaged(r,UUID.randomUUID().toString());
                if(Build.VERSION.SDK_INT>=29){
                    ContentValues values=new ContentValues();values.put(MediaStore.Images.Media.DISPLAY_NAME,title);
                    values.put(MediaStore.Images.Media.MIME_TYPE,"image/png");values.put(MediaStore.Images.Media.RELATIVE_PATH,Environment.DIRECTORY_PICTURES+"/FlipYear");values.put(MediaStore.Images.Media.IS_PENDING,1);
                    destination=getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,values);
                    if(destination==null)throw new IOException("无法创建手机照片");
                    copyToUri(f,destination);
                    ContentValues done=new ContentValues();done.put(MediaStore.Images.Media.IS_PENDING,0);
                    if(getContentResolver().update(destination,done,null,null)!=1)throw new IOException("手机相册提交失败");
                    destination=null;
                    runOnUiThread(()->savedPhone("已保存到手机 Pictures/FlipYear，新照片独立保留。"));
                }else{
                    final File stagedFile=f;f=null;
                    runOnUiThread(()->{
                        if(destroyed){stagedFile.delete();return;}
                        exportFile=stagedFile;
                        try{startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/png").putExtra(Intent.EXTRA_TITLE,title),EXPORT);}
                        catch(Exception e){stagedFile.delete();exportFile=null;savedPhone("无法打开保存位置。");}
                    });
                }
            }catch(Exception|OutOfMemoryError e){
                if(destination!=null)try{getContentResolver().delete(destination,null,null);}catch(Exception ignored){}
                runOnUiThread(()->savedPhone("未保存："+message(e)));
            }finally{if(f!=null&&!borrowed)f.delete();}
        });
    }
    private void copyToUri(File f,Uri dest)throws IOException{
        OriginalBytes.Identity identity;
        try(InputStream in=new FileInputStream(f);OutputStream out=getContentResolver().openOutputStream(dest,"wt")){
            if(out==null)throw new IOException("无法写入手机照片");
            identity=OriginalBytes.transfer(in,out,LargePng.LIMIT);
        }
        try(InputStream in=getContentResolver().openInputStream(dest)){OriginalBytes.transfer(in,null,LargePng.LIMIT).require(identity.size,identity.checksum);}
    }
    private void savedPhone(String value){if(destroyed)return;saving=false;status.setText(value);updateControls();if(plan()!=null)report.setText(value);}
    @Override protected void onActivityResult(int code,int resultCode,Intent data){
        super.onActivityResult(code,resultCode,data);
        if(code==LocalAiStudioActivity.REQUEST||code==HdRepairActivity.REQUEST){if(resultCode==RESULT_OK&&data!=null){setResult(RESULT_OK,data);finish();}return;}
        if(code!=EXPORT)return;
        File f=exportFile;exportFile=null;
        if(f==null||resultCode!=RESULT_OK||data==null||data.getData()==null){if(f!=null)f.delete();savedPhone("已取消保存。");return;}
        final Uri uri=data.getData();
        worker.execute(()->{
            try{copyToUri(f,uri);runOnUiThread(()->savedPhone("高清 PNG 已保存，字节校验一致。"));}
            catch(Exception e){runOnUiThread(()->savedPhone("保存未通过校验："+message(e)));}
            finally{f.delete();}
        });
    }
    @Override public void onBackPressed(){
        if(saving){Toast.makeText(this,"请等待 PNG 保存完成",Toast.LENGTH_SHORT).show();return;}
        if(working){
            new android.app.AlertDialog.Builder(this).setMessage("可切到后台继续高清化，原片不会改变。").setNegativeButton("后台继续",(d,w)->moveTaskToBack(true)).setNeutralButton("留在这里",null)
                .setPositiveButton("停止并返回",(d,w)->{requestStop();finish();}).show();
        }else super.onBackPressed();
    }
    @Override protected void onDestroy(){
        if(editor!=null)editor.dismiss();
        if(trialDialog!=null)trialDialog.dismiss();
        if(pixelZoom!=null)pixelZoom.dismiss();
        if(detailDialog!=null)detailDialog.dismiss();
        if(backgroundWork!=null){backgroundWork.finish(false,null);backgroundWork=null;}destroyed=true;cancel=true;if(guarded!=null){guarded.stop();guarded=null;}Thread t=activeThread;if(t!=null)t.interrupt();worker.shutdown();
        if(exportFile!=null)exportFile.delete();image.setImageDrawable(null);
        // Saving worker may still reference the result; do not recycle during an active write.
        if(!saving)clearResult();
        if(beforePreview!=null)beforePreview.recycle();
        super.onDestroy();
    }
}
