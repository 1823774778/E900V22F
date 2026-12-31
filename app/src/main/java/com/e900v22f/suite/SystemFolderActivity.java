package com.e900v22f.suite;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.*;

public final class SystemFolderActivity extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root=new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setBackgroundColor(0xff10192d);
        int d=(int)(getResources().getDisplayMetrics().density*64);
        TextView title=new TextView(this);
        title.setText("系统文件");title.setTextSize(27);title.setTextColor(0xffa7e9fb);title.setGravity(Gravity.CENTER);
        root.addView(title,d*6,d*2);
        for(String pkg:new String[]{getPackageName(),"com.xiaobaifile.tv", RemoteKeys.LIVE}){
            Intent i=pkg.equals(getPackageName())?new Intent(this,SettingsActivity.class):getPackageManager().getLaunchIntentForPackage(pkg);
            if(i==null)continue;
            Button button=new Button(this);button.setTextSize(19);
            button.setText(pkg.equals(getPackageName())?"E900 设置":pkg.equals(RemoteKeys.LIVE) ? "HTV" : "小白文件管理器");
            button.setOnClickListener(v->{try{startActivity(i);}catch(RuntimeException e){Toast.makeText(this,"应用不可用",0).show();}});
            root.addView(button,d*6,d);
        }
        setContentView(root);
    }
}
