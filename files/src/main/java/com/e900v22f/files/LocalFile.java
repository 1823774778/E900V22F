package com.e900v22f.files;

import android.content.*;
import android.database.*;
import android.net.Uri;
import android.os.*;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;
import java.io.*;
import java.util.Locale;

public final class LocalFile extends ContentProvider {
    public boolean onCreate(){return true;}
    static File file(String path){
        try {
            File f=new File(path).getCanonicalFile();
            String base=Environment.getExternalStorageDirectory().getCanonicalPath();
            if(f.getPath().startsWith(base+"/") || f.getPath().matches("/storage/[A-Fa-f0-9]{4}-[A-Fa-f0-9]{4}/.+"))return f;
        }catch(IOException ignored){}
        throw new SecurityException();
    }
    public String getType(Uri uri){
        String n=file(uri.getPath()).getName();
        String value=MimeTypeMap.getSingleton().getMimeTypeFromExtension(n.substring(n.lastIndexOf('.')+1).toLowerCase(Locale.ROOT));
        return value==null?"application/octet-stream":value;
    }
    public ParcelFileDescriptor openFile(Uri uri,String mode)throws FileNotFoundException{
        File f=file(uri.getPath());
        if(!mode.equals("r")||!f.isFile())throw new FileNotFoundException();
        return ParcelFileDescriptor.open(f,ParcelFileDescriptor.MODE_READ_ONLY);
    }
    public Cursor query(Uri uri,String[] columns,String s,String[] a,String order){
        File f=file(uri.getPath());
        if(columns==null)columns=new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE};
        MatrixCursor c=new MatrixCursor(columns);
        MatrixCursor.RowBuilder b=c.newRow();
        for(String k:columns)b.add(k.equals(OpenableColumns.DISPLAY_NAME)?f.getName():k.equals(OpenableColumns.SIZE)?f.length():null);
        return c;
    }
    public int update(Uri u,ContentValues v,String s,String[] a){throw new UnsupportedOperationException();}
    public int delete(Uri u,String s,String[] a){throw new UnsupportedOperationException();}
    public Uri insert(Uri u,ContentValues v){throw new UnsupportedOperationException();}
}
