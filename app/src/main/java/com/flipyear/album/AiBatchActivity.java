package com.flipyear.album;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentValues;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.database.Cursor;
import android.view.View;
import android.widget.*;
import com.flipyear.upscale.Upscaler;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.text.SimpleDateFormat;

/** Sequential batch processing of explicitly selected original photos; independent PNG copies only. */
public final class AiBatchActivity extends Activity {
    static final int REQUEST=223;
    static final String ITEMS="batchItems", RESULTS="batchResults";
    private final ArrayList<String> bookIds=new ArrayList<>(),targets=new ArrayList<>();
    private final ArrayList<Integer> rooms=new ArrayList<>();
    private final Map<String,String> dates=new HashMap<>();
    private Spinner destination;
    private boolean exitAfterStop;
    private static final int PICK=340,TREE=341,LIMIT=50,LIST_LIMIT=200;
    private final ArrayList<Item> items=new ArrayList<>();
    private final ExecutorService worker=Executors.newSingleThreadExecutor(r->new Thread(r,"FlipYear-AI-Batch"));
    private LinearLayout list;private TextView status,count,log;private Spinner mode,scale,noise,backend;
    private Button pick,all,start,stop;private ProgressBar overall,photo;
    private volatile boolean stopped,destroyed;private volatile Thread running;
    private boolean busy;private Uri tree;
    private static final class Item {
        final String id,name,hash;final long bytes;final Uri uri;boolean selected;
        Item(String id,String name,String hash,long bytes,Uri uri,boolean selected){this.id=id;this.name=name;this.hash=hash;this.bytes=bytes;this.uri=uri;this.selected=selected;}
    }
    @Override public void onCreate(Bundle state){
        super.onCreate(state);getWindow().setStatusBarColor(0xfff7f5ef);getWindow().setNavigationBarColor(0xfff7f5ef);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        targets.add("手机相册");bookIds.add("");rooms.add(LIMIT);
        try{
            String raw=getIntent().getStringExtra(ITEMS);
            if(raw!=null&&raw.length()<=240000){
                JSONObject envelope=new JSONObject(raw);
                JSONArray books=envelope.optJSONArray("books");
                if(books!=null)for(int i=0;i<books.length()&&i<200;i++){
                    JSONObject book=books.optJSONObject(i);if(book==null)continue;
                    String key=book.optString("id");int room=book.optInt("room");
                    if(key.isEmpty()||key.length()>100||key.startsWith("day:")||room<1||bookIds.contains(key))continue;
                    bookIds.add(key);rooms.add(room);
                    targets.add((book.optBoolean("current")?"当前相册 · ":"FlipYear · ")+book.optString("title")+"（余 "+room+" 页）");
                }
                JSONArray a=envelope.getJSONArray("entries");HashSet<String> ids=new HashSet<>();
                for(int i=0;i<a.length()&&items.size()<LIST_LIMIT;i++){
                    JSONObject j=a.optJSONObject(i);if(j==null)continue;
                    String id=j.optString("id");
                    if((!AlbumArchive.photoId(id)&&!id.matches("device-[1-9][0-9]{0,18}"))||!ids.add(id))continue;
                    dates.put(id,j.optString("date"));
                    items.add(new Item(id,j.optString("name","FlipYear"),j.optString("hash"),j.optLong("bytes"),null,j.optBoolean("selected",false)));
                }
            }
        }catch(Exception ignored){}
        build();refresh();
    }
    private int dp(float n){return (int)(n*getResources().getDisplayMetrics().density+.5);}
    private TextView text(String s,int size){TextView v=new TextView(this);v.setText(s);v.setTextSize(size);v.setTextColor(0xff26392e);return v;}
    private Button button(String s){Button b=new Button(this);b.setText(s);b.setAllCaps(false);return b;}
    private Spinner spinner(LinearLayout root,String title,String... values){
        root.addView(text(title,13));Spinner s=new Spinner(this);ArrayAdapter<String> a=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,values);
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);s.setAdapter(a);root.addView(s,new LinearLayout.LayoutParams(-1,dp(44)));return s;
    }
    private void build(){
        LinearLayout root=new LinearLayout(this);root.setOrientation(1);root.setPadding(dp(18),dp(12),dp(18),dp(22));root.setBackgroundColor(0xfff7f5ef);
        LinearLayout head=new LinearLayout(this);Button back=button("返回");back.setOnClickListener(v->onBackPressed());head.addView(back);TextView title=text("批量 AI 高清化",23);title.setPadding(dp(10),dp(10),0,0);head.addView(title);root.addView(head);
        root.addView(text("原像素分块处理，逐张保存新 PNG，不替换原片。每批最多 50 张。",13));
        LinearLayout buttons=new LinearLayout(this);pick=button("选择手机照片");pick.setOnClickListener(v->pick());buttons.addView(pick,new LinearLayout.LayoutParams(0,dp(52),1));
        all=button("选择前 50 张");all.setOnClickListener(v->{boolean clear=selectedCount()>0;int n=0;for(Item i:items)i.selected=!clear&&n++<LIMIT;refresh();});buttons.addView(all,new LinearLayout.LayoutParams(0,dp(52),1));root.addView(buttons);
        count=text("",14);root.addView(count);
        ScrollView photos=new ScrollView(this);list=new LinearLayout(this);list.setOrientation(1);photos.addView(list);root.addView(photos,new LinearLayout.LayoutParams(-1,dp(220)));
        destination=spinner(root,"保存到",targets.toArray(new String[0]));
        mode=spinner(root,"处理类型","快速照片","柔和修复","精细照片","动漫插画","独立降噪","自动选择 · 逐张分析");
        scale=spinner(root,"输出尺寸","1 倍","2 倍","4 倍");scale.setSelection(0);
        noise=spinner(root,"降噪强度（独立降噪有效）","轻微 10","适中 25","较强 50","强 75");noise.setSelection(1);
        backend=spinner(root,"推理方式","自动 GPU 优先","CPU 兼容模式");
        mode.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
            public void onItemSelected(AdapterView<?> p,View v,int i,long id){if(i==4)scale.setSelection(0);scale.setEnabled(!busy&&i!=4);noise.setEnabled(!busy&&i==4);}
            public void onNothingSelected(AdapterView<?> p){}
        });
        status=text("请选择待处理照片。",14);root.addView(status);
        overall=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);overall.setMax(100);root.addView(overall,new LinearLayout.LayoutParams(-1,dp(12)));
        photo=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);photo.setMax(100);root.addView(photo,new LinearLayout.LayoutParams(-1,dp(12)));
        LinearLayout controls=new LinearLayout(this);start=button("开始批量处理");start.setOnClickListener(v->begin());stop=button("停止");stop.setOnClickListener(v->cancel());controls.addView(start,new LinearLayout.LayoutParams(0,dp(52),2));controls.addView(stop,new LinearLayout.LayoutParams(0,dp(52),1));root.addView(controls);
        root.addView(text("手机副本保存在 Pictures/FlipYear/AI。选择 FlipYear 相册时，处理结束后返回并导入成功的副本。",12));
        log=text("",12);root.addView(log);
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);scroll.addView(root);setContentView(scroll);
    }
    private int selectedCount(){int n=0;for(Item i:items)if(i.selected)n++;return n;}
    private void refresh(){
        list.removeAllViews();int index=0;
        for(Item i:items){CheckBox box=new CheckBox(this);box.setSingleLine(true);box.setText((++index)+"  "+i.name);box.setChecked(i.selected);box.setEnabled(!busy);
            box.setOnCheckedChangeListener((b,checked)->{if(checked&&!i.selected&&selectedCount()>=LIMIT){b.setChecked(false);Toast.makeText(this,"每批最多 50 张",Toast.LENGTH_SHORT).show();return;}i.selected=checked;controls();});
            list.addView(box,new LinearLayout.LayoutParams(-1,dp(44)));
        }
        controls();
    }
    private void controls(){
        count.setText("已选 "+selectedCount()+" / "+items.size()+" 张");pick.setEnabled(!busy);all.setEnabled(!busy&&!items.isEmpty());all.setText(selectedCount()>0?"取消全选":"选择前 50 张");
        destination.setEnabled(!busy);start.setEnabled(!busy&&selectedCount()>0);stop.setEnabled(busy&&!stopped);mode.setEnabled(!busy);scale.setEnabled(!busy&&mode.getSelectedItemPosition()!=4);noise.setEnabled(!busy&&mode.getSelectedItemPosition()==4);backend.setEnabled(!busy);
    }
    private void pick(){
        Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try{startActivityForResult(intent,PICK);}catch(Exception e){status.setText("无法打开系统照片选择器");}
    }
    private String displayName(Uri u){
        try(Cursor c=getContentResolver().query(u,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){if(c!=null&&c.moveToFirst())return c.getString(0)==null?"FlipYear":c.getString(0);}
        catch(Exception ignored){}return "FlipYear";
    }
    private void addUri(Uri u){
        if(u==null||!"content".equals(u.getScheme()))return;
        if(items.size()>=LIST_LIMIT){int last=items.size()-1;while(last>=0&&(items.get(last).selected||items.get(last).uri!=null))last--;if(last<0)return;items.remove(last);}
        for(Item i:items)if(u.equals(i.uri))return;
        items.add(new Item("",displayName(u),"",0,u,selectedCount()<LIMIT));
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);if(result!=RESULT_OK||data==null)return;
        if(request==PICK){if(data.getClipData()!=null){for(int i=0;i<data.getClipData().getItemCount();i++)addUri(data.getClipData().getItemAt(i).getUri());}else addUri(data.getData());refresh();}
        if(request==TREE&&data.getData()!=null){tree=data.getData();begin();}
    }
    private void begin(){
        if(busy||selectedCount()==0)return;
        final int position=Math.max(0,destination.getSelectedItemPosition());
        final String book=bookIds.get(position);final boolean album=!book.isEmpty();
        if(selectedCount()>rooms.get(position)){status.setText("相册只剩 "+rooms.get(position)+" 页，请减少勾选或更换保存位置。");return;}
        if(!album&&Build.VERSION.SDK_INT<29&&tree==null){try{startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION),TREE);}catch(Exception e){status.setText("请使用支持文件夹选择的系统");}return;}
        final ArrayList<Item> selected=new ArrayList<>();for(Item item:items)if(item.selected&&selected.size()<LIMIT)selected.add(item);
        final Upscaler.Model selectedModel=new Upscaler.Model[]{Upscaler.Model.FAST_PHOTO,Upscaler.Model.GENTLE_PHOTO,Upscaler.Model.PHOTO,Upscaler.Model.ANIME,Upscaler.Model.DENOISE,Upscaler.Model.AUTO_SELECT}[mode.getSelectedItemPosition()];
        final int factor=selectedModel==Upscaler.Model.DENOISE?1:new int[]{1,2,4}[scale.getSelectedItemPosition()];
        final int sigma=new int[]{10,25,50,75}[noise.getSelectedItemPosition()];final Upscaler.Backend use=backend.getSelectedItemPosition()==1?Upscaler.Backend.CPU:Upscaler.Backend.AUTO;
        final Upscaler.Options options=new Upscaler.Options(selectedModel,use,factor,96,4,64_000_000L,sigma);
        stopped=false;busy=true;overall.setProgress(0);photo.setProgress(0);log.setText("");refresh();status.setText("准备处理 "+selected.size()+" 张照片…");
        worker.execute(()->{
            JSONArray manifest=new JSONArray();int success=0,failed=0,completed=0;running=Thread.currentThread();
            try(Upscaler sdk=new Upscaler(this)){
                for(Item item:selected){
                    if(stopped)break;int ordinal=completed+1;File staged=null;
                    try{
                        Uri source=item.uri;
                        if(source==null){if(AlbumArchive.photoId(item.id)&&item.bytes>0&&!item.hash.isEmpty())OriginalBytes.verify(CustomMedia.file(this,item.id),item.bytes,item.hash);source=OriginalMedia.photoUri(this,item.id);}
                        String token=UUID.randomUUID().toString();staged=AiUpscaleActivity.staged(this,token);
                        Upscaler.StreamResult result=sdk.enhanceToPng(getContentResolver(),source,staged,options,(done,total,actual)->{
                            if(stopped)throw new CancellationException();
                            if(done==0||done==total||done%4==0)runOnUiThread(()->{if(!destroyed){photo.setProgress((int)(100L*done/total));status.setText("第 "+ordinal+" / "+selected.size()+" 张 · "+actual+" · "+done+" / "+total+" 区块");}});
                        });
                        if(stopped)throw new CancellationException();
                        if(staged.length()<=0||staged.length()>AlbumArchive.MAX_VIDEO)throw new IOException("PNG 超出安全容量");
                        String filename=fileName(item.name,factor);
                        if(album){
                            manifest.put(new JSONObject().put("name",filename).put("date",dates.get(item.id)).put("token",token));
                            staged=null;
                        }else save(staged,filename);
                        success++;
                        runOnUiThread(()->item.selected=false);
                        report(item.name+(album?" · 待导入 ":" · 已保存 ")+result.width+" × "+result.height+" · "+AiUpscaleActivity.modelName(result.model));
                    }catch(CancellationException cancelled){break;}
                    catch(Exception|OutOfMemoryError|LinkageError error){failed++;report(item.name+"：失败，"+shortMessage(error));}
                    finally{if(staged!=null)staged.delete();}
                    completed++;
                    final int done=completed;runOnUiThread(()->{if(!destroyed){overall.setProgress(100*done/selected.size());photo.setProgress(0);}});
                }
            }finally{
                running=null;Thread.interrupted();final int ok=success,bad=failed,done=completed;final boolean interrupted=stopped;
                runOnUiThread(()->{
                    if(destroyed){
                        for(int k=0;k<manifest.length();k++)try{AiUpscaleActivity.staged(this,manifest.getJSONObject(k).getString("token")).delete();}catch(Exception ignored){}
                        return;
                    }
                    if(album&&manifest.length()>0){
                        setResult(RESULT_OK,new Intent().putExtra(AiUpscaleActivity.BOOK,book).putExtra(RESULTS,manifest.toString()));
                        if(bad>0||done<selected.size())Toast.makeText(this,"准备导入 "+ok+" 张，失败 "+bad+" 张，未处理 "+(selected.size()-done)+" 张",Toast.LENGTH_LONG).show();
                        finish();return;
                    }
                    if(exitAfterStop){finish();return;}
                    if(!destroyed){busy=false;status.setText((interrupted?"已停止":"批量完成")+" · 成功 "+ok+" 张 · 失败 "+bad+" 张 · 未处理 "+(selected.size()-done)+" 张");refresh();}});
            }
        });
    }
    private void report(String s){runOnUiThread(()->{if(!destroyed)log.append(s+"\n");});}
    private static String shortMessage(Throwable e){String m=e.getMessage();return m==null?e.getClass().getSimpleName():m.substring(0,Math.min(m.length(),160));}
    private static String fileName(String name,int scale){
        String stem=name.replaceAll("[^\\p{L}\\p{N}._-]","_");int dot=stem.lastIndexOf('.');if(dot>0)stem=stem.substring(0,dot);if(stem.length()>60)stem=stem.substring(0,60);
        return (stem.isEmpty()?"FlipYear":stem)+"_AI_"+scale+"x_"+new SimpleDateFormat("yyyyMMdd_HHmmss",Locale.US).format(new Date())+"_"+UUID.randomUUID().toString().substring(0,8)+".png";
    }
    private void save(File staged,String name)throws IOException{
        Uri destination=null;boolean success=false;
        try{
            if(Build.VERSION.SDK_INT>=29){
                ContentValues values=new ContentValues();values.put(MediaStore.Images.Media.DISPLAY_NAME,name);values.put(MediaStore.Images.Media.MIME_TYPE,"image/png");values.put(MediaStore.Images.Media.RELATIVE_PATH,Environment.DIRECTORY_PICTURES+"/FlipYear/AI");values.put(MediaStore.Images.Media.IS_PENDING,1);
                destination=getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,values);
            }else{
                Uri parent=DocumentsContract.buildDocumentUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree));
                destination=DocumentsContract.createDocument(getContentResolver(),parent,"image/png",name);
            }
            if(destination==null)throw new IOException("无法创建输出文件");
            OriginalBytes.Identity identity;
            try(InputStream in=new FileInputStream(staged);OutputStream out=getContentResolver().openOutputStream(destination,"wt")){
                if(out==null)throw new IOException("无法写入输出文件");identity=OriginalBytes.transfer(in,out,AlbumArchive.MAX_VIDEO);
            }
            try(InputStream in=getContentResolver().openInputStream(destination)){OriginalBytes.transfer(in,null,AlbumArchive.MAX_VIDEO).require(identity.size,identity.checksum);}
            if(stopped)throw new CancellationException();
            if(Build.VERSION.SDK_INT>=29){ContentValues done=new ContentValues();done.put(MediaStore.Images.Media.IS_PENDING,0);if(getContentResolver().update(destination,done,null,null)!=1)throw new IOException("提交失败");}
            success=true;
        }finally{if(!success&&destination!=null)try{if(Build.VERSION.SDK_INT>=29)getContentResolver().delete(destination,null,null);else DocumentsContract.deleteDocument(getContentResolver(),destination);}catch(Exception ignored){}}
    }
    private void cancel(){stopped=true;Thread t=running;if(t!=null)t.interrupt();stop.setEnabled(false);status.setText("正在停止，已经保存的照片将保留…");}
    @Override public void onBackPressed(){if(!busy){super.onBackPressed();return;}new AlertDialog.Builder(this).setMessage("停止当前批次并返回？已处理的照片将按所选位置保存。").setNegativeButton("继续",null).setPositiveButton("停止并返回",(d,w)->{exitAfterStop=true;cancel();}).show();}
    @Override protected void onDestroy(){destroyed=true;stopped=true;Thread t=running;if(t!=null)t.interrupt();worker.shutdown();super.onDestroy();}
}
