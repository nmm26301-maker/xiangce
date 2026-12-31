package com.flipyear.album;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.net.Uri;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.*;

/** Offline specialist restoration independent of the preceding LaMa/skin model directory. */
public final class HdRepairActivity extends Activity {
    static final int REQUEST=454;
    private static final int IMPORT=721,EXPORT=722;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private volatile boolean dead,cancelled;
    private boolean busy,processing;
    private Uri source;
    private String book,date,name;
    private Bitmap original,result,workingOriginal;
    private RetouchView preview;
    private TextView status,modelStatus,dimensions,hint,strengthLabel;
    private Spinner mode,quality;
    private SeekBar strength;
    private CheckBox doubleSize;
    private Button importButton,deleteButton,run,stop,saveAlbum,saveFile,compare;
    private boolean showOriginal;
    private int memory;
    private File directory(){return new File(getFilesDir(),"hd-repair-models");}
    private File model(int i){return new File(directory(),HdRepairModels.NAMES[i]);}
    private boolean installed(int i){return model(i).isFile();}
    private int dp(float x){return Math.round(x*getResources().getDisplayMetrics().density);}
    private String str(String x){return x==null?"":x;}
    private String message(Throwable t){return t.getMessage()==null?t.getClass().getSimpleName():t.getMessage();}
    private TextView label(String text,int font){TextView t=new TextView(this);t.setTextColor(0xff273b35);t.setTextSize(font);t.setText(text);t.setPadding(0,dp(5),0,dp(5));return t;}
    private Button button(LinearLayout p,String text,Runnable r){Button b=new Button(this);b.setText(text);b.setAllCaps(false);b.setOnClickListener(v->r.run());p.addView(b,new LinearLayout.LayoutParams(-1,dp(48)));return b;}
    private Spinner spinner(LinearLayout p,String... entries){Spinner s=new Spinner(this);ArrayAdapter<String> a=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,entries);a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);s.setAdapter(a);p.addView(s,new LinearLayout.LayoutParams(-1,dp(50)));return s;}
    @Override protected void onCreate(Bundle saved){
        super.onCreate(saved);Intent i=getIntent();book=str(i.getStringExtra(AiUpscaleActivity.BOOK));date=str(i.getStringExtra(AiUpscaleActivity.DATE));name=str(i.getStringExtra(AiUpscaleActivity.NAME));
        memory=((ActivityManager)getSystemService(ACTIVITY_SERVICE)).getMemoryClass();
        build();
        try{source=OriginalMedia.photoUri(this,i.getStringExtra(AiUpscaleActivity.SOURCE));}
        catch(Exception e){status.setText("原片不可用："+message(e));return;}
        busy=true;refresh();worker.execute(()->{
            try{
                Bitmap b=PhotoDecoder.decode(getContentResolver(),source,memory<192?1600:memory<320?2048:3072);
                runOnUiThread(()->{if(dead){b.recycle();return;}original=b;preview.setImageBitmap(b);dimensions.setText("编辑预览 "+b.getWidth()+" × "+b.getHeight()+" · 原片完整保留");busy=false;status.setText("选择修复方式并导入其模型。");refresh();});
            }catch(Exception|OutOfMemoryError e){failed(e);}
        });
    }
    private void build(){
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setPadding(dp(16),dp(12),dp(16),dp(20));root.setBackgroundColor(0xfff7f5ef);
        TextView heading=label("AI 高清修复",23);heading.setTypeface(null,Typeface.BOLD);root.addView(heading);
        root.addView(label("独立神经网络恢复真实照片的观感，手机离线处理，不上传原片。",13));
        dimensions=label("正在读取原片…",13);root.addView(dimensions);
        preview=new RetouchView(this);preview.setScaleType(ImageView.ScaleType.FIT_CENTER);preview.setBackgroundColor(0xff15201d);root.addView(preview,new LinearLayout.LayoutParams(-1,dp(320)));
        root.addView(label("修复方式",17));
        mode=spinner(root,"人脸高清重建 · GFPGAN v1.4","全图去运动模糊 · NAFNet");
        hint=label("",13);root.addView(hint);
        modelStatus=label("",13);root.addView(modelStatus);
        importButton=button(root,"导入本版高清修复 ZIP / 单个 ONNX",()->pick(IMPORT,"*/*"));
        deleteButton=button(root,"清理已导入的高清修复模型",()->new AlertDialog.Builder(this).setMessage("只删除高清模型，不会影响原片、已保存相册或上一版工具箱。").setNegativeButton("取消",null).setPositiveButton("删除",(d,w)->{for(int n=0;n<3;n++)model(n).delete();refresh();}).show());
        root.addView(label("去模糊工作尺寸（较大尺寸耗时更长）",13));
        quality=spinner(root,"长边 640 像素 · 快速测试","长边 960 像素 · 标准","长边 1536 像素 · 慢速精细","编辑原尺寸 · 很慢");quality.setSelection(1);
        doubleSize=new CheckBox(this);doubleSize.setText("小图输出 2×（人脸 AI 重建，背景普通放大）");doubleSize.setChecked(true);root.addView(doubleSize);
        strengthLabel=label("修复融合强度 65%",14);root.addView(strengthLabel);
        strength=new SeekBar(this);strength.setMax(100);strength.setProgress(65);root.addView(strength);
        strength.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){public void onProgressChanged(SeekBar b,int n,boolean u){strengthLabel.setText("修复融合强度 "+n+"%");}public void onStartTrackingTouch(SeekBar b){}public void onStopTrackingTouch(SeekBar b){}});
        run=button(root,"开始本地神经网络修复",()->process());
        stop=button(root,"停止（当前模型区块结束后）",()->{cancelled=true;stop.setEnabled(false);status.setText("正在请求停止…");});
        status=label("准备中",14);status.setTextColor(0xff276348);root.addView(status);
        compare=button(root,"原图 / 滑动对比",()->toggle());
        button(root,"放大查看当前修复细节",()->detail());
        saveAlbum=button(root,"另存到当前相册",()->export(null));
        saveFile=button(root,"另存 PNG 到手机",()->pick(EXPORT,"image/png"));
        button(root,"返回原有 AI 高清化",()->onBackPressed());
        mode.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){public void onItemSelected(AdapterView<?> p,View v,int pos,long id){refresh();}public void onNothingSelected(AdapterView<?> p){}});
        ScrollView scroll=new ScrollView(this);scroll.addView(root);setContentView(scroll);refresh();
    }
    private int selected(){return Math.max(0,mode.getSelectedItemPosition());}
    private boolean ready(){return selected()==0?installed(0)&&installed(1):installed(2);}
    private void refresh(){
        if(run==null)return;
        int m=selected();boolean idle=!busy&&original!=null;
        hint.setText(m==0?"自动检测并对齐最多 4 张较大的人脸，补全模糊五官。生成细节可能不完全等同于真实原貌，建议先用 40% 至 65%。":"使用真实 GoPro 去运动模糊网络分块处理明暗细节，保持色彩。不是普通锐化；严重失焦、无法辨认的文字不保证恢复。");
        modelStatus.setText(ready()?"模型已导入 · 离线可用":m==0?"需要 YuNet + GFPGAN，约 86MB":"需要 NAFNet，约 92MB");
        mode.setEnabled(!busy);quality.setEnabled(!busy&&m==1);doubleSize.setEnabled(!busy&&m==0&&memory>=192);
        strength.setEnabled(idle);importButton.setEnabled(!busy);deleteButton.setEnabled(!busy&&(installed(0)||installed(1)||installed(2)));
        run.setEnabled(idle&&ready());stop.setEnabled(processing&&!cancelled);
        compare.setEnabled(idle&&result!=null);saveAlbum.setEnabled(idle&&result!=null&&!book.isEmpty());saveFile.setEnabled(idle&&result!=null);
    }
    private void pick(int request,String type){
        if(busy)return;
        try{Intent i=new Intent(request==EXPORT?Intent.ACTION_CREATE_DOCUMENT:Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(type);if(request==EXPORT)i.putExtra(Intent.EXTRA_TITLE,"FlipYear-HD-"+System.currentTimeMillis()+".png");startActivityForResult(i,request);}
        catch(ActivityNotFoundException e){status.setText("手机没有可用文件选择器。");}
    }
    private void failed(Throwable e){runOnUiThread(()->{if(dead)return;busy=false;processing=false;status.setText("未完成："+message(e));refresh();});}
    private void post(String text){runOnUiThread(()->{if(!dead&&processing&&!cancelled)status.setText(text);});}
    private void importModels(Uri uri){
        if(busy)return;busy=true;status.setText("正在复制、校验 SHA-256 及模型结构…");refresh();
        worker.execute(()->{
            File[] staged=new File[3];boolean[] loaded=new boolean[3];
            try{
                if(!directory().isDirectory()&&!directory().mkdirs())throw new IOException("模型目录不可用");
                for(int n=0;n<3;n++){staged[n]=new File(directory(),HdRepairModels.NAMES[n]+".part");staged[n].delete();}
                try(InputStream raw=getContentResolver().openInputStream(uri)){
                    if(raw==null)throw new IOException("无法读取模型包");
                    BufferedInputStream stream=new BufferedInputStream(raw);stream.mark(4);int a=stream.read(),b=stream.read();stream.reset();
                    if(a==0x50&&b==0x4b){
                        try(ZipInputStream zip=new ZipInputStream(stream)){
                            ZipEntry entry;int count=0;
                            while((entry=zip.getNextEntry())!=null){
                                if(++count>12||entry.isDirectory())throw new IOException("模型包格式不正确");
                                String n=entry.getName();int index=Arrays.asList(HdRepairModels.NAMES).indexOf(n);
                                if(index>=0){if(loaded[index])throw new IOException("发现重复模型");copyModel(zip,staged[index],index);loaded[index]=true;}
                                else if(n.equals("README.md")||n.equals("MODEL-SOURCES.txt")||n.equals("GFPGAN-LICENSE.txt")||n.equals("YUNET-LICENSE.txt")||n.equals("NAFNET-LICENSE.txt"))OriginalBytes.transfer(zip,null,128_000);
                                else throw new IOException("无法识别的包内文件："+n);
                                zip.closeEntry();
                            }
                        }
                        if(!loaded[0]&&!loaded[1]&&!loaded[2])throw new IOException("没有可安装模型");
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
                for(int n=0;n<3;n++)if(loaded[n])HdRepairModels.validate(staged[n],n);
                for(int n=0;n<3;n++)if(loaded[n]&&!staged[n].renameTo(model(n)))throw new IOException("模型安装失败");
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
    private void process(){
        if(busy||original==null||!ready())return;
        int m=selected(),edge=new int[]{640,960,1536,3072}[Math.max(0,quality.getSelectedItemPosition())];
        float amount=strength.getProgress()/100f;boolean doubleOutput=doubleSize.isChecked()&&memory>=192;
        if(amount<=0){status.setText("请选择大于 0% 的修复强度。");return;}
        busy=true;processing=true;cancelled=false;status.setText("正在初始化离线模型，首次较慢…");refresh();
        worker.execute(()->{
            Bitmap base=original,edited=null;
            try{
                if(m==1&&Math.max(base.getWidth(),base.getHeight())>edge)base=PhotoDecoder.decode(getContentResolver(),source,edge);
                edited=m==0?HdRepairModels.faces(base,model(0),model(1),amount,doubleOutput,this::post,()->cancelled||dead):HdRepairModels.deblur(base,model(2),amount,this::post,()->cancelled||dead);
                if(cancelled||dead)throw new InterruptedException("已取消处理");
                final Bitmap e=edited,b=base;edited=null;base=original;
                runOnUiThread(()->{
                    if(dead){e.recycle();if(b!=original)b.recycle();return;}
                    if(result!=null)result.recycle();if(workingOriginal!=null&&workingOriginal!=original)workingOriginal.recycle();
                    result=e;workingOriginal=b;showOriginal=false;preview.setImageBitmap(e);preview.showSplit(b,e);
                    dimensions.setText("修复结果 "+e.getWidth()+" × "+e.getHeight()+" · 原片保留");
                    busy=false;processing=false;status.setText("神经网络已完成。左右拖动对比，可另存独立 PNG。");refresh();
                });
            }catch(Exception|OutOfMemoryError|LinkageError e){failed(e);}
            finally{if(edited!=null)edited.recycle();if(base!=original)base.recycle();}
        });
    }
    private void toggle(){if(result==null)return;showOriginal=!showOriginal;if(showOriginal){preview.showSplit(null,null);preview.setImageBitmap(workingOriginal);}else{preview.setImageBitmap(result);preview.showSplit(workingOriginal,result);}}
    private void detail(){
        if(busy||result==null){Toast.makeText(this,"先完成修复",Toast.LENGTH_SHORT).show();return;}
        // Center zoom with both images cropped to the same normalized coordinates. No giant duplicate bitmaps.
        RetouchView compareView=new RetouchView(this);compareView.setScaleType(ImageView.ScaleType.FIT_CENTER);compareView.setBackgroundColor(0xff15201d);
        Bitmap a=crop(workingOriginal),b=crop(result);compareView.setImageBitmap(b);compareView.showSplit(a,b);
        AlertDialog d=new AlertDialog.Builder(this).setTitle("中心局部 · 滑动对比").setView(compareView).setPositiveButton("关闭",null).create();
        d.setOnDismissListener(v->{a.recycle();b.recycle();});d.show();compareView.getLayoutParams().height=dp(420);compareView.requestLayout();
    }
    private Bitmap crop(Bitmap b){int w=Math.max(1,b.getWidth()/2),h=Math.max(1,b.getHeight()/2);Bitmap crop=Bitmap.createBitmap(b,(b.getWidth()-w)/2,(b.getHeight()-h)/2,w,h);return crop==b?crop.copy(Bitmap.Config.ARGB_8888,false):crop;}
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
    @Override protected void onActivityResult(int req,int code,Intent data){super.onActivityResult(req,code,data);if(code!=RESULT_OK||data==null||data.getData()==null)return;if(req==IMPORT)importModels(data.getData());else if(req==EXPORT)export(data.getData());}
    @Override public void onBackPressed(){if(busy){Toast.makeText(this,"请先等待或停止当前修复。",Toast.LENGTH_SHORT).show();return;}super.onBackPressed();}
    @Override protected void onDestroy(){dead=true;cancelled=true;worker.shutdown();if(!busy){if(result!=null)result.recycle();if(workingOriginal!=null&&workingOriginal!=original)workingOriginal.recycle();if(original!=null)original.recycle();}super.onDestroy();}
}
