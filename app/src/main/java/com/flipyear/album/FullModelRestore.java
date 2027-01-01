package com.flipyear.album;

import java.io.*;
import java.util.*;
import java.util.zip.*;

/** Reads only the six leading, hash-pinned data assets of the 2.22.0 offline APK. */
final class FullModelRestore {
    private static final String PREFIX="assets/extra-ai/";
    static boolean accepts(ZipEntry first){return first!=null&&first.getName().startsWith(PREFIX);}
    interface Progress{void show(int index);}
    static synchronized int restore(File files,ZipInputStream zip,ZipEntry first,Progress progress)throws IOException{
        Map<String,File> targets=new LinkedHashMap<>();
        Map<String,String> hashes=new HashMap<>();
        Map<String,Long> limits=new HashMap<>();
        for(int i=0;i<2;i++){
            String n=LocalAiModels.NAMES[i];
            targets.put(n,new File(new File(files,"local-ai-models"),n));
            hashes.put(n,i==0?LocalAiModels.LAMA_SHA:LocalAiModels.SKIN_SHA);
            limits.put(n,i==0?220_000_000L:70_000_000L);
        }
        for(int i=0;i<HdRepairModels.NAMES.length;i++){
            String n=HdRepairModels.NAMES[i];
            targets.put(n,new File(new File(files,"hd-repair-models"),n));
            hashes.put(n,HdRepairModels.SHA[i]);limits.put(n,HdRepairModels.LIMITS[i]);
        }
        Set<String> seen=new HashSet<>();
        Map<String,File> staged=new LinkedHashMap<>();
        try{
            for(int i=0;i<targets.size();i++){
                ZipEntry e=i==0?first:zip.getNextEntry();
                if(!accepts(e))throw new IOException("请选 2.22.0 的完整离线安装包");
                String n=e.getName().substring(PREFIX.length());
                if(!targets.containsKey(n)||!seen.add(n))throw new IOException("模型名称不符或重复");
                progress.show(i+1);
                File target=targets.get(n),dir=target.getParentFile();
                String expected=hashes.get(n);
                boolean have=target.isFile()&&target.length()<=limits.get(n)&&expected.equals(OriginalBytes.sha256(target));
                if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException("无法建立模型目录");
                if(!have)staged.put(n,File.createTempFile("restore-",".part",dir));
                try(FileOutputStream out=have?null:new FileOutputStream(staged.get(n))){
                    if(!expected.equals(OriginalBytes.transfer(zip,out,limits.get(n)).checksum))
                        throw new IOException("模型校验未通过，请检查旧安装包");
                    if(out!=null)out.getFD().sync();
                }
                zip.closeEntry();
            }
            for(String n:staged.keySet())if(!staged.get(n).renameTo(targets.get(n)))
                throw new IOException("模型写入失败，请检查剩余空间");
            return staged.size();
        }finally{for(File f:staged.values())f.delete();}
    }
}
