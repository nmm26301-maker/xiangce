package com.flipyear.album;

import android.content.Context;
import java.io.*;
import java.util.*;

/** The full APK ships six extra signed assets. Imports in the original locations remain usable. */
final class ExtraModels {
    private final Context context;
    private final Set<String> bundled=new HashSet<>();
    private static final String ROOT="extra-ai";
    ExtraModels(Context c){
        context=c.getApplicationContext();
        try{
            String[] items=context.getAssets().list(ROOT);
            if(items!=null)Collections.addAll(bundled,items);
        }catch(IOException ignored){}
    }
    boolean contains(File model){return bundled.contains(model.getName());}
    boolean ready(File model){return model.isFile()||contains(model);}
    File prepare(File dest,String expected,long limit)throws IOException{
        synchronized(ExtraModels.class){
            if(dest.isFile() && dest.length()<=limit && expected.equals(OriginalBytes.sha256(dest)))return dest;
            if(!contains(dest))throw new IOException("缺少可用的模型，请重新导入。");
            File dir=dest.getParentFile();
            if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException("无法创建模型目录");
            File temp=File.createTempFile("bundled-",".part",dir);
            try{
                try(InputStream in=context.getAssets().open(ROOT+"/"+dest.getName(),android.content.res.AssetManager.ACCESS_STREAMING);
                    FileOutputStream out=new FileOutputStream(temp)){
                    OriginalBytes.Identity id=OriginalBytes.transfer(in,out,limit);
                    if(!expected.equals(id.checksum))throw new IOException("内置模型校验失败");
                    out.getFD().sync();
                }
                if(!temp.renameTo(dest))throw new IOException("模型保存失败，请检查存储空间");
                return dest;
            }finally{temp.delete();}
        }
    }
}
