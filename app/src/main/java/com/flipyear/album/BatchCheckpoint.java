package com.flipyear.album;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.IOException;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;

/** One private resume list. Only acknowledged items are removed. No photos are stored here. */
final class BatchCheckpoint {
    static final String QUEUE="aiQueueV1", WRITING="aiWritingV1", SUBMITTED="aiSubmittedV1";
    private final SharedPreferences prefs;
    BatchCheckpoint(Context c){prefs=c.getSharedPreferences("album-media",0);}
    JSONObject read(){
        try{String s=prefs.getString(QUEUE,"");if(s==null||s.isEmpty())return null;
            JSONObject data=new JSONObject(s);JSONArray rows=data.getJSONArray("rows");
            return rows.length()>0&&rows.length()<=50?data:null;
        }catch(Exception e){return null;}
    }
    boolean hasWork(){return read()!=null;}
    String uncertain(){return prefs.getString(WRITING,"");}
    boolean clear(){return prefs.edit().remove(QUEUE).remove(WRITING).commit();}
    void start(JSONObject data)throws IOException{
        if(data.optJSONArray("rows")==null||data.optJSONArray("rows").length()<1||data.optJSONArray("rows").length()>50)
            throw new IOException("无效的批量记录");
        if(!prefs.edit().putString(QUEUE,data.toString()).remove(WRITING).commit())throw new IOException("无法记录批次，请检查可用空间");
    }
    void beforePublish(String row)throws IOException{
        if(!prefs.edit().putString(WRITING,row).commit())throw new IOException("无法保存写入进度");
    }
    void completePhone(String row,boolean published)throws IOException{
        SharedPreferences.Editor edit=prefs.edit();
        if(row.equals(uncertain()))edit.remove(WRITING);
        if(published)prune(edit,java.util.Collections.singleton(row));
        if(!edit.commit())throw new IOException("进度保存失败，请先检查手机副本");
    }
    static void submitted(SharedPreferences.Editor edit,Collection<String> rows){
        if(rows.isEmpty())edit.remove(SUBMITTED);else edit.putStringSet(SUBMITTED,new HashSet<>(rows));
    }
    void acknowledge(SharedPreferences.Editor edit,boolean keep)throws JSONException{
        Set<String> rows=prefs.getStringSet(SUBMITTED,java.util.Collections.emptySet());
        if(keep&&rows!=null&&!rows.isEmpty())prune(edit,rows);
        edit.remove(SUBMITTED);
    }
    private void prune(SharedPreferences.Editor edit,Set<String> done){
        JSONObject data=read();if(data==null)return;
        JSONArray rows=data.optJSONArray("rows");
        for(int i=rows.length()-1;i>=0;i--){
            JSONObject row=rows.optJSONObject(i);
            if(row!=null&&done.contains(row.optString("key")))rows.remove(i);
        }
        if(rows.length()==0)edit.remove(QUEUE);else edit.putString(QUEUE,data.toString());
    }
}
