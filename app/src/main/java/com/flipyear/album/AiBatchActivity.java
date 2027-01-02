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
import com.flipyear.upscale.Selection;
import com.flipyear.upscale.SelectionPreset;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.text.SimpleDateFormat;

/** Sequential batch processing of explicitly selected original photos; independent PNG copies only. */
public final class AiBatchActivity extends Activity {
    static final int REQUEST=223;
    private PhotoWorkService.Handle backgroundWork;
    static final String ITEMS="batchItems", RESULTS="batchResults";
    private final ArrayList<String> bookIds=new ArrayList<>(),targets=new ArrayList<>();
    private final ArrayList<Integer> rooms=new ArrayList<>();
    private final Map<String,String> dates=new HashMap<>();
    private Spinner destination;
    private StrengthControl strength;
    private boolean exitAfterStop,restored;
    private BatchCheckpoint checkpoint;
    private File resumeDir(){return new File(getCacheDir(),"ai-batch-resume");}
    private Button resume,forget,pause;
    private final Object pauseLock=new Object();
    private volatile boolean paused;
    private int restoredCount;
    private static final int PICK=340,TREE=341,LIMIT=50,LIST_LIMIT=200;
    private final ArrayList<Item> items=new ArrayList<>();
    private final ExecutorService worker=Executors.newSingleThreadExecutor(r->new Thread(r,"FlipYear-AI-Batch"));
    private LinearLayout list;private TextView status,count,log;private Spinner mode,scale,noise,backend;
    private Button autoBatch,pick,all,start,stop;private ProgressBar overall,photo;
    private volatile boolean stopped,destroyed;private volatile Thread running;
    private boolean busy;private Uri tree;
    private static final class Item {
        final String key=UUID.randomUUID().toString();
        final String id,name,hash;final long bytes;final Uri uri;boolean selected,verify,invalid;
        SelectionPreset preset=new SelectionPreset();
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
        checkpoint=new BatchCheckpoint(this);build();refresh();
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
        root.addView(text("每批最多 50 张，高清 PNG 单独保存。中断后按相同设置重试，自动复用完整的区块行。",13));
        LinearLayout saved=new LinearLayout(this);
        resume=button("恢复上次选择");resume.setOnClickListener(v->restoreQueue());
        forget=button("清除记录");forget.setOnClickListener(v->new AlertDialog.Builder(this)
            .setMessage("清除批量任务记录和批量续算缓存？已保存的照片和原片都会保留。")
            .setNegativeButton("返回",null).setPositiveButton("清除",(d,w)->{
                if(checkpoint.clear()){
                    restored=false;refresh();status.setText("已清除任务记录，正在清理缓存。");
                    worker.execute(()->{
                        int n=Upscaler.clearResumeCache(resumeDir());
                        runOnUiThread(()->{if(!destroyed&&!busy){refresh();status.setText("已清除任务记录和 "+n+" 份批量续算缓存。");}});
                    });
                }
                else status.setText("无法清除任务记录。");
            }).show());
        saved.addView(resume,new LinearLayout.LayoutParams(0,dp(48),2));saved.addView(forget,new LinearLayout.LayoutParams(0,dp(48),1));root.addView(saved);
        LinearLayout buttons=new LinearLayout(this);pick=button("选择手机照片");pick.setOnClickListener(v->pick());buttons.addView(pick,new LinearLayout.LayoutParams(0,dp(52),1));
        all=button("选择前 50 张");all.setOnClickListener(v->{boolean clear=selectedCount()>0;int n=0;for(Item i:items)i.selected=!clear&&!i.verify&&!i.invalid&&n++<LIMIT;refresh();});buttons.addView(all,new LinearLayout.LayoutParams(0,dp(52),1));root.addView(buttons);
        root.addView(text("点全图设置选区，再点套用，可选连拍匹配。",13));
        LinearLayout summary=new LinearLayout(this);summary.setGravity(android.view.Gravity.CENTER_VERTICAL);
        count=text("",13);summary.addView(count,new LinearLayout.LayoutParams(0,-2,1));
        undoCopy=regionButton("撤销套用",false);undoCopy.setOnClickListener(v->undoCopy());
        summary.addView(undoCopy,new LinearLayout.LayoutParams(dp(78),dp(34)));root.addView(summary,new LinearLayout.LayoutParams(-1,dp(42)));
        ScrollView photos=new ScrollView(this);list=new LinearLayout(this);list.setOrientation(1);photos.addView(list);photos.setNestedScrollingEnabled(true);
        photos.setOnTouchListener((v,e)->{
            if(e.getActionMasked()==android.view.MotionEvent.ACTION_DOWN&&
              (v.canScrollVertically(1)||v.canScrollVertically(-1)))v.getParent().requestDisallowInterceptTouchEvent(true);
            return false;
        });root.addView(photos,new LinearLayout.LayoutParams(-1,dp(208)));
        destination=spinner(root,"保存到",targets.toArray(new String[0]));
        autoBatch=regionButton("AI 精修并另存所选照片",true);
        root.addView(autoBatch,new LinearLayout.LayoutParams(-1,dp(48)));
        autoBatch.setOnClickListener(v->{
            if(!busy&&!loadingArea&&selectedCount()>0){
                if(mode.getSelectedItemPosition()<6){mode.setSelection(12);scale.setSelection(0);backend.setSelection(0);}
                else if(mode.getSelectedItemPosition()<10){scale.setSelection(0);backend.setSelection(1);}
                begin();
            }
        });
        mode=spinner(root,"处理类型","快速照片","柔和修复","精细照片","动漫插画","独立降噪","自动选择 · 逐张分析","自动修图 · 柔和","自动修图 · 通透","自动修图 · 智能","自动修图 · 强效","AI 重建 · 旧版精修","自然精修 · 柔和光色","AI 精修 · 原片细节恢复");
        strength=new StrengthControl(this,100,null);root.addView(strength);
        root.addView(text("快捷精修默认原尺寸。AI 精修可选 2 倍或 4 倍，逐张处理。自然档更快。",13));
        scale=spinner(root,"输出尺寸","1 倍","2 倍","4 倍");scale.setSelection(0);
        noise=spinner(root,"降噪强度（独立降噪有效）","轻微 10","适中 25","较强 50","强 75");noise.setSelection(1);
        backend=spinner(root,"推理方式","自动 GPU 优先","CPU 兼容模式");
        mode.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
            public void onItemSelected(AdapterView<?> p,View v,int i,long id){boolean fixed=i>=6&&i<10;
                autoBatch.setText((fixed?(i==6?"柔和":i==7?"通透":i==8?"智能":"强效")+"修图":i==10?"AI 重建":i==11?"自然精修":"AI 精修")+"并另存所选照片");
                if(i==4||fixed)scale.setSelection(0);if(fixed||i==11)backend.setSelection(1);
                backend.setEnabled(!busy&&!fixed&&i!=11);scale.setEnabled(!busy&&i!=4&&!fixed);noise.setEnabled(!busy&&i==4);}
            public void onNothingSelected(AdapterView<?> p){}
        });
        status=text("请选择待处理照片。",14);root.addView(status);
        overall=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);overall.setMax(100);root.addView(overall,new LinearLayout.LayoutParams(-1,dp(12)));
        photo=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);photo.setMax(100);root.addView(photo,new LinearLayout.LayoutParams(-1,dp(12)));
        LinearLayout controls=new LinearLayout(this);start=button("开始批量处理");start.setOnClickListener(v->begin());pause=button("暂停");pause.setOnClickListener(v->togglePause());
        stop=button("停止");stop.setOnClickListener(v->cancel());controls.addView(start,new LinearLayout.LayoutParams(0,dp(52),2));
        controls.addView(pause,new LinearLayout.LayoutParams(0,dp(52),1));controls.addView(stop,new LinearLayout.LayoutParams(0,dp(52),1));root.addView(controls);
        root.addView(text("手机副本保存在 Pictures/FlipYear/AI。选择 FlipYear 相册时，处理结束后返回并导入成功的副本。",12));
        log=text("",12);root.addView(log);
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);scroll.addView(root);setContentView(scroll);
    }
    private boolean loadingArea;
    private SelectionDialog editor;
    private AlertDialog copyDialog;
    private Button undoCopy;
    private final Map<Item,SelectionPreset> undo=new HashMap<>();
    private String describe(Item item){
        if(item.invalid)return "需重设";
        if(item.preset.size()==0)return "全图";
        int protectedCount=0;
        for(Selection s:item.preset.selections())if(s.protect)protectedCount++;
        int enhance=item.preset.size()-protectedCount;
        return (enhance>0?"增强"+enhance:"")+(protectedCount>0?(enhance>0?" · ":"")+"保护"+protectedCount:"");
    }
    private Button regionButton(String label,boolean active){
        Button b=button(label);b.setTextSize(13);b.setPadding(0,0,0,0);
        b.setMinimumWidth(0);b.setMinWidth(0);b.setElevation(0);b.setStateListAnimator(null);
        android.graphics.drawable.GradientDrawable bg=new android.graphics.drawable.GradientDrawable();
        bg.setCornerRadius(dp(10));bg.setColor(active?0xff23664e:0xffe2ebe4);
        b.setTextColor(active?Color.WHITE:0xff22503c);b.setBackground(bg);
        b.setEnabled(!busy&&!loadingArea);if(!b.isEnabled())b.setAlpha(.55f);
        return b;
    }
    private void addRow(Item i,int index){
        LinearLayout row=new LinearLayout(this);row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        CheckBox box=new CheckBox(this);box.setSingleLine(true);box.setEllipsize(android.text.TextUtils.TruncateAt.END);
        box.setTextSize(14);box.setTextColor(0xff20372e);
        box.setText(index+"  "+(i.verify?"待核对 · ":"")+i.name);
        box.setChecked(i.selected);box.setEnabled(!busy&&!loadingArea&&!i.invalid);
        box.setOnCheckedChangeListener((b,checked)->{
            if(checked&&!i.selected&&selectedCount()>=LIMIT){b.setChecked(false);toast("每批最多 50 张");return;}
            i.selected=checked;controls();
        });
        row.addView(box,new LinearLayout.LayoutParams(0,dp(50),1));
        boolean custom=i.preset.size()>0;
        Button edit=regionButton(describe(i),custom);
        edit.setContentDescription("编辑 "+i.name+" 的增强范围，"+describe(i));
        edit.setOnClickListener(v->editArea(i));
        row.addView(edit,new LinearLayout.LayoutParams(dp(custom?102:76),dp(38)));
        if(custom){
            Button copy=regionButton("套用",false);
            copy.setContentDescription("将 "+i.name+" 的选区套用到已选照片");
            copy.setOnClickListener(v->copyArea(i));
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(48),dp(38));lp.leftMargin=dp(5);
            row.addView(copy,lp);
        }
        list.addView(row,new LinearLayout.LayoutParams(-1,dp(52)));
    }
    private void toast(String message){Toast.makeText(this,message,Toast.LENGTH_SHORT).show();}
    private Uri photoSource(Item item)throws IOException{
        if(item.uri!=null)return item.uri;
        if(AlbumArchive.photoId(item.id)&&item.bytes>0&&!item.hash.isEmpty())
            OriginalBytes.verify(CustomMedia.file(this,item.id),item.bytes,item.hash);
        return OriginalMedia.photoUri(this,item.id);
    }
    private void editArea(Item item){
        if(busy||loadingArea||destroyed||editor!=null)return;
        loadingArea=true;refresh();count.setText("读取预览 · "+item.name);
        worker.execute(()->{
            try{
                android.graphics.Bitmap image=PhotoDecoder.decode(getContentResolver(),photoSource(item),1000);
                runOnUiThread(()->{
                    if(destroyed||isFinishing()){image.recycle();return;}
                    loadingArea=false;refresh();
                    editor=new SelectionDialog(this,image,item.preset.selections(),areas->{
                        if(destroyed)return;
                        item.preset=new SelectionPreset(areas);item.invalid=false;
                        clearUndo();refresh();
                    });
                    editor.onClose(()->{editor=null;image.recycle();});
                });
            }catch(Exception|OutOfMemoryError error){
                runOnUiThread(()->{if(!destroyed){loadingArea=false;refresh();toast("预览读取失败，请检查照片或重新授权");}});
            }
        });
    }
    private MatchReview review;
    private final Set<Item> excluded=new HashSet<>();
    private void clearUndo(){undo.clear();excluded.clear();}
    private void copyArea(Item from){
        if(busy||loadingArea||from.preset.size()==0||review!=null)return;
        final Map<Item,SelectionPreset> changed=new LinkedHashMap<>();
        final List<Item> targets=new ArrayList<>();
        int modified=0;
        for(Item target:items)if(target.selected&&target!=from&&!target.invalid){
            targets.add(target);
            if(!Arrays.equals(target.preset.selections(),from.preset.selections())){
                changed.put(target,target.preset);if(target.preset.size()>0)modified++;
            }
        }
        if(targets.isEmpty()){toast("请勾选其他需要套用的照片");return;}
        copyDialog=new AlertDialog.Builder(this).setTitle("套用选区 · "+targets.size()+" 张")
            .setMessage("连拍匹配会根据画面方向、位置和大小调整选框。请在预览中核对范围，原片不会旋转。\n\n按比例套用会直接修改 "+changed.size()+" 张，其中 "+modified+" 张已有选区。")
            .setNegativeButton("取消",null)
            .setNeutralButton("连拍匹配",(d,w)->matchArea(from,targets))
            .setPositiveButton("按比例套用",(d,w)->{
                if(destroyed||busy||loadingArea||changed.isEmpty())return;
                clearUndo();undo.putAll(changed);
                for(Item target:changed.keySet())target.preset=from.preset;
                refresh();
            }).show();
        copyDialog.getButton(-1).setEnabled(!changed.isEmpty());
    }
    private void matchArea(Item from,List<Item> targets){
        if(busy||destroyed||loadingArea||isFinishing()||review!=null)return;
        review=new MatchReview(this,worker,from.preset,targets.size(),new MatchReview.Input(){
            private Item at(int index){return index<0?from:targets.get(index);}
            public android.graphics.Bitmap preview(int index,int edge)throws IOException{
                return PhotoDecoder.decode(getContentResolver(),photoSource(at(index)),edge);
            }
            public String name(int index){return at(index).name;}
            public void commit(SelectionPreset[] proposals){
                if(destroyed||busy)return;
                clearUndo();
                for(int i=0;i<proposals.length;i++){
                    Item target=targets.get(i);undo.put(target,target.preset);
                    if(proposals[i]==null){target.selected=false;excluded.add(target);}
                    else target.preset=proposals[i];
                }
                refresh();
                toast("已套用 "+(proposals.length-excluded.size())+" 张，跳过 "+excluded.size()+" 张");
            }
        },()->review=null);
    }
    private void undoCopy(){
        if(busy||loadingArea||undo.isEmpty())return;
        int selected=selectedCount();
        for(Item item:excluded)if(!item.selected&&items.contains(item))selected++;
        if(selected>LIMIT){toast("请先减少勾选，撤销后每批不得超过 50 张");return;}
        for(Map.Entry<Item,SelectionPreset> e:undo.entrySet())e.getKey().preset=e.getValue();
        for(Item item:excluded)item.selected=true;
        clearUndo();refresh();
    }
    private JSONObject encodeItem(Item item)throws org.json.JSONException{
        return new JSONObject().put("key",item.key).put("id",item.id).put("name",item.name)
            .put("hash",item.hash).put("bytes",item.bytes).put("regions",item.preset.encode())
            .put("uri",item.uri==null?"":item.uri.toString()).put("date",dates.get(item.id));
    }
    private int selectedCount(){int n=0;for(Item i:items)if(i.selected)n++;return n;}
    private void refresh(){
        JSONObject data=checkpoint.read();
        boolean visible=data!=null&&!busy;
        resume.setVisibility(visible?View.VISIBLE:View.GONE);String[] cache=busy?null:resumeDir().list();
        forget.setVisibility(visible||(!busy&&cache!=null&&cache.length>0)?View.VISIBLE:View.GONE);
        forget.setText(visible?"清除记录":"清除缓存");
        if(visible)resume.setText("恢复上次选择 · "+data.optJSONArray("rows").length()+" 张");
        list.removeAllViews();int index=0;
        for(Item item:items)addRow(item,++index);
        controls();
    }
    private void controls(){
        int local=0;for(Item item:items)if(item.selected&&item.preset.size()>0)local++;
        count.setText("已选 "+selectedCount()+" / "+items.size()+" 张  ·  局部 "+local+" 张");
        undoCopy.setVisibility(undo.isEmpty()||busy?View.GONE:View.VISIBLE);
        undoCopy.setEnabled(!loadingArea);
        resume.setEnabled(!loadingArea);forget.setEnabled(!loadingArea);
        pick.setEnabled(!busy&&!loadingArea);all.setEnabled(!busy&&!loadingArea&&!items.isEmpty());all.setText(selectedCount()>0?"取消全选":"选择前 50 张");
        pause.setEnabled(busy&&!stopped);pause.setText(paused?"继续":"暂停");
        strength.allow(!busy);destination.setEnabled(!busy);start.setEnabled(!busy&&!loadingArea&&selectedCount()>0);autoBatch.setEnabled(start.isEnabled());autoBatch.setAlpha(start.isEnabled()?1f:.45f);stop.setEnabled(busy&&!stopped);mode.setEnabled(!busy);scale.setEnabled(!busy&&mode.getSelectedItemPosition()!=4&&(mode.getSelectedItemPosition()<6||mode.getSelectedItemPosition()>=10));noise.setEnabled(!busy&&mode.getSelectedItemPosition()==4);backend.setEnabled(!busy&&(mode.getSelectedItemPosition()<6||mode.getSelectedItemPosition()==10||mode.getSelectedItemPosition()==12));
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
        for(Item i:items)if(u.equals(i.uri)){if(!i.invalid&&!i.selected&&selectedCount()<LIMIT)i.selected=true;return;}
        if(items.size()>=LIST_LIMIT){int last=items.size()-1;while(last>=0&&(items.get(last).selected||undo.containsKey(items.get(last))||items.get(last).uri!=null))last--;if(last<0)return;items.remove(last);}
        items.add(new Item("",displayName(u),"",0,u,selectedCount()<LIMIT));
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);if(result!=RESULT_OK||data==null)return;
        if(request==PICK){if(data.getClipData()!=null){for(int i=0;i<data.getClipData().getItemCount();i++)addUri(data.getClipData().getItemAt(i).getUri());}else addUri(data.getData());refresh();}
        if(request==TREE&&data.getData()!=null){tree=data.getData();begin();}
    }
    private void restoreQueue(){
        if(busy)return;
        JSONObject job=checkpoint.read();if(job==null){refresh();return;}
        int pos=bookIds.indexOf(job.optString("book"));
        if(pos<0){status.setText("上次的目标相册已满或已移除，请先腾出页数或清除记录。");return;}
        JSONArray rows=job.optJSONArray("rows");
        String uncertain=checkpoint.uncertain();ArrayList<Item> recovered=new ArrayList<>();
        boolean check=false,invalid=false;
        for(int i=0;i<rows.length();i++){
            JSONObject r=rows.optJSONObject(i);if(r==null)continue;
            String id=r.optString("id"),u=r.optString("uri"),name=r.optString("name","FlipYear");
            Uri uri=u.isEmpty()?null:Uri.parse(u);
            if(uri==null&&!(AlbumArchive.photoId(id)||id.matches("device-[1-9][0-9]{0,18}")))continue;
            if(uri!=null&&!"content".equals(uri.getScheme()))continue;
            boolean verify=!uncertain.isEmpty()&&uncertain.equals(r.optString("key"));check|=verify;
            if(!id.isEmpty())dates.put(id,r.optString("date"));
            Item item=new Item(id,name,r.optString("hash"),r.optLong("bytes"),uri,!verify);item.verify=verify;
            if(r.has("regions")||job.optInt("regionVersion",0)!=0){
                try{item.preset=SelectionPreset.decode(r.optString("regions",""));}
                catch(IllegalArgumentException bad){item.invalid=true;item.selected=false;invalid=true;}
            }
            recovered.add(item);
        }
        if(recovered.isEmpty()){status.setText("任务记录不可用，请重新选择照片。");return;}
        clearUndo();items.clear();items.addAll(recovered);destination.setSelection(pos);
        mode.setSelection(Math.max(0,Math.min(12,job.optInt("mode"))));
        scale.setSelection(Math.max(0,Math.min(2,job.optInt("scale"))));
        strength.value(job.optInt("strength",100));
        noise.setSelection(Math.max(0,Math.min(3,job.optInt("noise",1))));
        backend.setSelection(job.optInt("backend")==1?1:0);
        restored=true;restoredCount=recovered.size();refresh();
        if(invalid)toast("有选区记录损坏，已取消勾选，请点需重设重新设置");
        String hint=check?"有一张写入状态待核对，已取消勾选。请先检查手机相册。":"请确认参数后开始，将检查可复用的区块。";
        status.setText("已恢复 "+recovered.size()+" 项。"+hint+" 手机文件如需授权，请重新选择。");
    }
    private void togglePause(){
        if(!busy||stopped)return;
        synchronized(pauseLock){paused=!paused;pauseLock.notifyAll();}
        pause.setText(paused?"继续":"暂停");
        status.setText(paused?"将在当前区块处理完后暂停，保持页面打开即可继续。":"正在继续处理…");
    }
    private void awaitRunning(){
        synchronized(pauseLock){
            while(paused&&!stopped)try{pauseLock.wait();}catch(InterruptedException e){Thread.currentThread().interrupt();throw new CancellationException();}
        }
        if(stopped||Thread.currentThread().isInterrupted())throw new CancellationException();
    }
    private void begin(){
        if(busy||loadingArea||selectedCount()==0)return;
        if(checkpoint.hasWork()&&(!restored||selectedCount()<restoredCount)){
            new AlertDialog.Builder(this).setMessage("开始本批会替换之前的未完成任务记录，原片和已保存的副本不会改变。")
                .setNegativeButton("返回",null).setPositiveButton("开始本批",(d,w)->beginConfirmed()).show();return;
        }
        beginConfirmed();
    }
    private void beginConfirmed(){
        if(busy||selectedCount()==0)return;
        final int position=Math.max(0,destination.getSelectedItemPosition());
        final String book=bookIds.get(position);final boolean album=!book.isEmpty();
        if(selectedCount()>rooms.get(position)){status.setText("相册只剩 "+rooms.get(position)+" 页，请减少勾选或更换保存位置。");return;}
        if(!album&&Build.VERSION.SDK_INT<29&&tree==null){try{startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION),TREE);}catch(Exception e){status.setText("请使用支持文件夹选择的系统");}return;}
        final ArrayList<Item> selected=new ArrayList<>();for(Item item:items)if(item.selected&&selected.size()<LIMIT)selected.add(item);
        final Upscaler.Model selectedModel=new Upscaler.Model[]{Upscaler.Model.FAST_PHOTO,Upscaler.Model.GENTLE_PHOTO,Upscaler.Model.PHOTO,Upscaler.Model.ANIME,Upscaler.Model.DENOISE,Upscaler.Model.AUTO_SELECT,Upscaler.Model.AUTO_RETOUCH,Upscaler.Model.RETOUCH_VIVID,Upscaler.Model.RETOUCH_SMART,Upscaler.Model.RETOUCH_STRONG,Upscaler.Model.RETOUCH_HD,Upscaler.Model.RETOUCH_FINE,Upscaler.Model.RETOUCH_AI}[mode.getSelectedItemPosition()];
        final int factor=(selectedModel==Upscaler.Model.DENOISE||selectedModel==Upscaler.Model.AUTO_RETOUCH||selectedModel==Upscaler.Model.RETOUCH_VIVID||selectedModel==Upscaler.Model.RETOUCH_SMART||selectedModel==Upscaler.Model.RETOUCH_STRONG)?1:new int[]{1,2,4}[scale.getSelectedItemPosition()];
        final int sigma=selectedModel==Upscaler.Model.DENOISE?new int[]{10,25,50,75}[noise.getSelectedItemPosition()]:25;final Upscaler.Backend use=backend.getSelectedItemPosition()==1?Upscaler.Backend.CPU:Upscaler.Backend.AUTO;
        final Upscaler.Options options=new Upscaler.Options(selectedModel,use,factor,(selectedModel==Upscaler.Model.RETOUCH_AI||selectedModel==Upscaler.Model.RETOUCH_HD||selectedModel==Upscaler.Model.RETOUCH_FINE)?160:96,4,64_000_000L,sigma).withStrength(strength.value());
        final JSONObject job=new JSONObject();
        try{
            JSONArray rows=new JSONArray();
            for(Item item:selected)rows.put(encodeItem(item));
            job.put("regionVersion",1).put("rows",rows).put("book",book).put("mode",mode.getSelectedItemPosition())
                .put("scale",scale.getSelectedItemPosition()).put("noise",noise.getSelectedItemPosition())
                .put("strength",options.strength).put("backend",backend.getSelectedItemPosition());
        }catch(Exception error){status.setText("无法准备任务清单");return;}
        backgroundWork=PhotoWorkService.start(this,"FlipYear · 批量修图",this::cancel,status,overall);
        if(backgroundWork==null)return;
        clearUndo();restored=false;paused=false;stopped=false;busy=true;overall.setProgress(0);photo.setProgress(0);log.setText("");refresh();status.setText("准备处理 "+selected.size()+" 张照片…");
        worker.execute(()->{
            try{checkpoint.start(job);}
            catch(IOException e){runOnUiThread(()->{if(!destroyed){endBackground(false,null);busy=false;refresh();status.setText(shortMessage(e));}});return;}
            JSONArray manifest=new JSONArray();int success=0,failed=0,completed=0;running=Thread.currentThread();
            try(Upscaler sdk=new Upscaler(this)){
                for(Item item:selected){
                    if(stopped)break;int ordinal=completed+1;File staged=null;
                    try{
                        awaitRunning();Uri source=photoSource(item);
                        Upscaler.Options perPhoto=item.preset.applyTo(options);
                        String token=UUID.randomUUID().toString();staged=AiUpscaleActivity.staged(this,token);
                        Upscaler.StreamResult result=sdk.enhanceToPngResumable(getContentResolver(),source,staged,resumeDir(),perPhoto,(done,total,actual)->{
                            awaitRunning();
                            if(done==0||done==total||done%4==0)runOnUiThread(()->{if(!destroyed&&!paused&&!stopped){photo.setProgress((int)(100L*done/total));status.setText("第 "+ordinal+" / "+selected.size()+" 张 · "+actual+" · "+done+" / "+total+" 区块");}});
                        });
                        awaitRunning();
                        if(staged.length()<=0||staged.length()>AlbumArchive.MAX_VIDEO)throw new IOException("PNG 超出安全容量");
                        String filename=fileName(item.name,factor);
                        if(album){
                            manifest.put(new JSONObject().put("checkpoint",item.key).put("name",filename).put("date",dates.get(item.id)).put("token",token));
                            staged=null;
                        }else save(staged,filename,item.key);
                        success++;
                        runOnUiThread(()->item.selected=false);
                        report(item.name+" · "+describe(item)+(album?" · 待导入 ":" · 已保存 ")+result.width+" × "+result.height+" · "+AiUpscaleActivity.modelName(result.model)+" · "+options.strength+"%"+(result.adjustments!=null&&options.strength>0?" · "+AiUpscaleActivity.adjustments(result.adjustments):"")+(result.reusedTiles>0?" · 已复用 "+result.reusedTiles+" 个区块":""));
                    }catch(CancellationException cancelled){break;}
                    catch(Exception|OutOfMemoryError|LinkageError error){failed++;report(item.name+"：失败，"+shortMessage(error));}
                    finally{if(staged!=null)staged.delete();}
                    completed++;
                    final int done=completed;runOnUiThread(()->{if(!destroyed){overall.setProgress(100*done/selected.size());photo.setProgress(0);}});
                }
            }finally{
                running=null;paused=false;Thread.interrupted();final int ok=success,bad=failed,done=completed;final boolean interrupted=stopped;
                runOnUiThread(()->{
                    if(destroyed){
                        for(int k=0;k<manifest.length();k++)try{AiUpscaleActivity.staged(this,manifest.getJSONObject(k).getString("token")).delete();}catch(Exception ignored){}
                        return;
                    }
                    endBackground(!interrupted&&ok>0,"批量修图完成 · 成功 "+ok+" 张 · 失败 "+bad+" 张");
                    if(album&&manifest.length()>0){
                        setResult(RESULT_OK,new Intent().putExtra(AiUpscaleActivity.BOOK,book).putExtra(RESULTS,manifest.toString()));
                        if(bad>0||done<selected.size())Toast.makeText(this,"准备导入 "+ok+" 张，失败 "+bad+" 张，未处理 "+(selected.size()-done)+" 张",Toast.LENGTH_LONG).show();
                        finish();return;
                    }
                    if(exitAfterStop){finish();return;}
                    if(!destroyed){busy=false;restored=true;restoredCount=selected.size()-ok;status.setText((interrupted?"已停止":"批量完成")+" · 成功 "+ok+" 张 · 失败 "+bad+" 张 · 未处理 "+(selected.size()-done)+" 张");refresh();}});
            }
        });
    }
    private void report(String s){runOnUiThread(()->{if(!destroyed)log.append(s+"\n");});}
    private static String shortMessage(Throwable e){String m=e.getMessage();return m==null?e.getClass().getSimpleName():m.substring(0,Math.min(m.length(),160));}
    private static String fileName(String name,int scale){
        String stem=name.replaceAll("[^\\p{L}\\p{N}._-]","_");int dot=stem.lastIndexOf('.');if(dot>0)stem=stem.substring(0,dot);if(stem.length()>60)stem=stem.substring(0,60);
        return (stem.isEmpty()?"FlipYear":stem)+"_AI_"+scale+"x_"+new SimpleDateFormat("yyyyMMdd_HHmmss",Locale.US).format(new Date())+"_"+UUID.randomUUID().toString().substring(0,8)+".png";
    }
    private void save(File staged,String name,String key)throws IOException{
        Uri destination=null;boolean success=false,tracked=false;
        try{
            checkpoint.beforePublish(key);tracked=true;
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
        }finally{
            if(!success&&destination!=null)try{if(Build.VERSION.SDK_INT>=29)getContentResolver().delete(destination,null,null);else DocumentsContract.deleteDocument(getContentResolver(),destination);}catch(Exception ignored){}
            if(tracked)checkpoint.completePhone(key,success);
        }
    }
    private void endBackground(boolean success,String message){if(backgroundWork!=null){backgroundWork.finish(success,message);backgroundWork=null;}}
    private void cancel(){stopped=true;synchronized(pauseLock){paused=false;pauseLock.notifyAll();}pause.setEnabled(false);Thread t=running;if(t!=null)t.interrupt();stop.setEnabled(false);status.setText("正在停止，已经保存的照片将保留…");}
    @Override public void onBackPressed(){if(!busy){super.onBackPressed();return;}new AlertDialog.Builder(this).setMessage("可以在后台继续处理本批照片，已完成的照片将保留。").setNegativeButton("后台继续",(d,w)->moveTaskToBack(true)).setNeutralButton("留在这里",null).setPositiveButton("停止并返回",(d,w)->{exitAfterStop=true;cancel();}).show();}
    @Override protected void onDestroy(){endBackground(false,null);destroyed=true;if(editor!=null)editor.dismiss();if(review!=null)review.dismiss();if(copyDialog!=null)copyDialog.dismiss();stopped=true;synchronized(pauseLock){paused=false;pauseLock.notifyAll();}Thread t=running;if(t!=null)t.interrupt();worker.shutdown();super.onDestroy();}
}
