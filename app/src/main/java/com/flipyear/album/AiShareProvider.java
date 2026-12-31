package com.flipyear.album;

import android.content.*;
import android.database.*;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;
import java.io.*;

/** Only user-shared temporary photo copies, with OS-enforced per-URI read permissions. */
public final class AiShareProvider extends ContentProvider {
    static File directory(Context c){return new File(c.getCacheDir(),"ai-external-share");}
    static Uri uri(Context c,File f){return Uri.parse("content://"+c.getPackageName()+".ai-share/"+f.getName());}
    private File file(Uri uri)throws FileNotFoundException{
        if(uri.getPathSegments().size()!=1)throw new FileNotFoundException();
        String name=uri.getLastPathSegment();
        if(name==null||!name.matches("[0-9a-f-]{36}\\.(jpg|jpeg|png|webp|heic|heif|avif|dng|gif|bmp|tif|tiff|img)"))throw new FileNotFoundException();
        File f=new File(directory(getContext()),name);
        if(!f.isFile())throw new FileNotFoundException();return f;
    }
    public boolean onCreate(){return true;}
    @Override public String getType(Uri uri){try{String name=file(uri).getName();String type=MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substring(name.lastIndexOf('.')+1));return type==null?"image/*":type;}catch(Exception e){return null;}}
    @Override public ParcelFileDescriptor openFile(Uri uri,String mode)throws FileNotFoundException{if(!"r".equals(mode))throw new FileNotFoundException("read only");return ParcelFileDescriptor.open(file(uri),ParcelFileDescriptor.MODE_READ_ONLY);}
    @Override public Cursor query(Uri uri,String[] projection,String selection,String[] selectionArgs,String sort){
        try{File f=file(uri);String[] cols=projection==null?new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE}:projection;
            MatrixCursor result=new MatrixCursor(cols);Object[] row=new Object[cols.length];for(int i=0;i<cols.length;i++){if(OpenableColumns.DISPLAY_NAME.equals(cols[i]))row[i]=f.getName();else if(OpenableColumns.SIZE.equals(cols[i]))row[i]=f.length();}result.addRow(row);return result;
        }catch(FileNotFoundException e){return null;}
    }
    @Override public Uri insert(Uri u,ContentValues v){throw new UnsupportedOperationException();}
    @Override public int update(Uri u,ContentValues v,String s,String[] a){throw new UnsupportedOperationException();}
    @Override public int delete(Uri u,String s,String[] a){throw new UnsupportedOperationException();}
}
