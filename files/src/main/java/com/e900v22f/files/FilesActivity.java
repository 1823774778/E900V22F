package com.e900v22f.files;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.*;
import android.widget.*;
import android.text.format.Formatter;
import android.view.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

public final class FilesActivity extends Activity {
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private final ArrayList<File> roots=new ArrayList<>();
    private final Map<File,Integer> selected=new HashMap<>();
    private TextView header;
    private ListView list;
    private File folder;
    private int token;
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        LinearLayout box=new LinearLayout(this); box.setOrientation(1);box.setBackgroundColor(0xff102738);
        int p=(int)(32*getResources().getDisplayMetrics().density);box.setPadding(p,p,p,p);
        header=new TextView(this);header.setTextSize(23);header.setTextColor(0xffffd794);
        header.setSingleLine();header.setEllipsize(android.text.TextUtils.TruncateAt.START);
        box.addView(header,-1,p*2);
        list=new ListView(this);list.setSelector(android.R.color.holo_blue_dark);box.addView(list,-1,-1);setContentView(box);
        if(checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE)!=0)
            requestPermissions(new String[]{android.Manifest.permission.READ_EXTERNAL_STORAGE},1);
        else start();
    }
    public void onRequestPermissionsResult(int code,String[] names,int[] results){
        if(results.length>0&&results[0]==0)start();else header.setText("小白文件夹   ·   请允许读取存储后重新打开");
    }
    private void start(){
        roots.add(Environment.getExternalStorageDirectory());
        File[] disks=new File("/storage").listFiles();
        if(disks!=null)for(File d:disks)if(d.getName().matches("[A-Fa-f0-9]{4}-[A-Fa-f0-9]{4}"))roots.add(d);
        show(null);
    }
    private void show(File dir){
        int id=++token;folder=dir;list.setEnabled(false);
        String path=dir==null?"存储设备":dir.getPath();
        header.setText("小白文件夹    /    "+path);
        io.execute(()->{
            File[] files=dir==null?roots.toArray(new File[0]):dir.listFiles(f->!f.isHidden());
            List<File> entries=files==null?new ArrayList<>():new ArrayList<>(Arrays.asList(files));
            if(dir!=null)entries.sort(Comparator.comparing((File f)->!f.isDirectory()).thenComparing(File::getName,String.CASE_INSENSITIVE_ORDER));
            ArrayList<String> labels=new ArrayList<>();
            for(File f:entries)labels.add(dir==null?(f.equals(roots.get(0))?"内部存储":"移动存储    "+f.getName()):
                    f.isDirectory()?"▸    "+f.getName():f.getName()+"      "+Formatter.formatShortFileSize(this,f.length()));
            if(labels.isEmpty())labels.add(files==null?"无法读取，按返回退出":"空文件夹");
            runOnUiThread(()->{
                if(id!=token || isDestroyed())return;
                list.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_list_item_1,labels));
                list.setEnabled(true);list.requestFocus();list.setSelection(Math.min(labels.size()-1,selected.getOrDefault(dir,0)));
                list.setOnItemClickListener((a,v,i,l)->{
                    if(entries.isEmpty())return;
                    selected.put(dir,i);File f=entries.get(i);
                    try{
                        if(dir!=null)f=LocalFile.file(f.getPath());
                        if(f.isDirectory()){show(f);return;}
                        Uri uri=new Uri.Builder().scheme("content").authority("com.e900v22f.files.read").path(f.getPath()).build();
                        startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(uri,getContentResolver().getType(uri))
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
                    }catch(RuntimeException ex){Toast.makeText(this,"无法读取或没有可打开此文件的应用",0).show();}
                });
            });
        });
    }
    @Override public void onBackPressed(){if(folder==null)finish();else show(roots.contains(folder)?null:folder.getParentFile());}
    @Override protected void onDestroy(){token++;io.shutdownNow();super.onDestroy();}
}
