package com.flipyear.album;
import java.util.zip.*;
import java.io.*;

public final class GuardTest {
    static void require(boolean ok){if(!ok)throw new AssertionError();}
    static int restore(File files, File apk)throws IOException{
        try(ZipInputStream z=new ZipInputStream(new BufferedInputStream(new FileInputStream(apk)))){
            return FullModelRestore.restore(files,z,z.getNextEntry(),i->{});
        }
    }
    public static void main(String[] argv)throws Exception{
        require(FourXPolicy.fits(1024,1536)&&FourXPolicy.fits(2000,2000));
        require(!FourXPolicy.fits(2001,2000)&&!FourXPolicy.fits(8193,1)&&!FourXPolicy.fits(0,1));
        require(FourXPolicy.retry(false,false,false));
        require(!FourXPolicy.retry(true,false,false)&&!FourXPolicy.retry(false,true,false)&&!FourXPolicy.retry(false,false,true));
        require(FourXPolicy.limit(false,0)==25000&&FourXPolicy.limit(false,1)==45000&&FourXPolicy.limit(true,1)==90000);
        System.out.println("4x output limits and retry rules PASS");
        if(argv.length!=2)return;
        File files=new File(argv[1]);
        if(!files.mkdir())throw new IOException("use an empty new test path");
        File apk=new File(argv[0]);
        require(restore(files,apk)==6);
        System.out.println("full restore PASS");
        require(restore(files,apk)==0);
        System.out.println("repeat restore PASS");
        File item=new File(files,"hd-repair-models/face_detection_yunet_2023mar.onnx");
        require(item.delete());
        require(restore(files,apk)==1);
        System.out.println("one missing model PASS");
        for(String name:new String[]{"assets/extra-ai/../../data","assets/extra-ai/lama_fp32.onnx"}){
            ByteArrayOutputStream data=new ByteArrayOutputStream();
            try(ZipOutputStream z=new ZipOutputStream(data)){
                z.putNextEntry(new ZipEntry(name));z.write(1);z.closeEntry();
            }
            try(ZipInputStream z=new ZipInputStream(new ByteArrayInputStream(data.toByteArray()))){
                FullModelRestore.restore(files,z,z.getNextEntry(),i->{});throw new AssertionError();
            }catch(IOException expected){}
        }
        require(!new File(files,"data").exists());
        System.out.println("bad input rejection PASS");
    }
}
