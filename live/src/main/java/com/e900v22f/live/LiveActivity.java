package com.e900v22f.live;

import android.app.Activity;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;

/** Full-screen remote player. Only packaged channel IDs can be selected. */
public final class LiveActivity extends Activity {
    private static final class Station {
        String group, name;
        boolean page;
        List<String> urls = new ArrayList<>();
        Station(String group,String name) { this.group=group; this.name=name; }
    }
    private final Map<String,Station> stations = new LinkedHashMap<>();
    private final List<String> groups = new ArrayList<>(Arrays.asList("全部","收藏"));
    private final List<Station> visible = new ArrayList<>();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private LinearLayout pane;
    private FrameLayout screen;
    private TextView title, status, guide, channels;
    private VideoView video;
    private android.webkit.WebView browser;
    private boolean rendered;
    private Station playing;
    private int row, group, attempt, version, route;
    private boolean active;
    private long lastPosition;
    private int stalled;
    private final Runnable timeout = this::retry;
    private final Runnable hide = () -> { if (playing!=null && video!=null && video.isPlaying()) status.setVisibility(View.GONE); };
    private final Runnable watch = new Runnable(){
        public void run(){
            if (!active || video==null) return;
            int pos=video.getCurrentPosition();
            if (pos>0 && lastPosition==pos) stalled++; else stalled=0;
            lastPosition=pos;
            if (stalled>=5) retry(); else handler.postDelayed(this,2000);
        }
    };
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private TextView text(int size,int color){
        TextView v=new TextView(this); v.setTextSize(size); v.setTextColor(color);
        v.setGravity(Gravity.CENTER_VERTICAL); v.setPadding(dp(18),0,dp(16),0); return v;
    }
    private boolean favorite(Station station){return getPreferences(0).getBoolean("fav/"+station.name,false);}
    private void read() throws IOException {
        try(BufferedReader in=new BufferedReader(new InputStreamReader(getAssets().open("channels.txt"),"UTF-8"))){
            String line;
            while((line=in.readLine())!=null){
                String[] a=line.split("\\|");
                if(a.length!=3 || !a[2].startsWith("https://")) continue;
                if(!groups.contains(a[0]))groups.add(a[0]);
                Station station=stations.computeIfAbsent(a[1],key->new Station(a[0],key));
                station.urls.add(a[2]);
            }
        }
    }
    private void pages(){
        String[] names={"综合","财经","综艺","中文国际","体育","电影","国防军事","电视剧","纪录","科教","戏曲","社会与法","新闻","少儿","音乐","奥林匹克","农业农村"};
        String[] types={"综合","财经","综艺","国际","体育","影视","军事","影视","纪录","科教","戏曲","社会","新闻","少儿","音乐","体育","农业"};
        for(int i=0;i<names.length;i++){
            String title="CCTV-"+(i+1)+" "+names[i]+" · 官网";
            Station st=new Station(types[i],title);
            st.page=true;
            st.urls.add("https://tv.cctv.com/live/cctv"+(i+1)+"/");
            if(!groups.contains(st.group))groups.add(st.group);
            stations.put(title,st);
        }
    }
    private void closePage(){
        if(browser==null)return;
        screen.removeView(browser);browser.stopLoading();browser.destroy();browser=null;
    }
    private void page(Station st){
        stop();
        pane.setVisibility(View.GONE);status.setVisibility(View.GONE);
        Uri url=Uri.parse(st.urls.get(0));
        try{
            browser=new android.webkit.WebView(this);
            browser.getSettings().setAllowFileAccess(false);
            browser.getSettings().setAllowContentAccess(false);
            browser.getSettings().setJavaScriptEnabled(true);
            browser.getSettings().setMediaPlaybackRequiresUserGesture(false);
            browser.getSettings().setLoadWithOverviewMode(true);
            browser.getSettings().setUseWideViewPort(true);
            browser.setWebViewClient(new android.webkit.WebViewClient(){
                @Override public boolean shouldOverrideUrlLoading(android.webkit.WebView view,android.webkit.WebResourceRequest request){
                    Uri u=request.getUrl();
                    return !"https".equals(u.getScheme()) || !"tv.cctv.com".equals(u.getHost());
                }
            });
            screen.addView(browser,-1,-1);
            browser.requestFocus();
            browser.loadUrl(url.toString());
            Toast.makeText(this,"央视官网 · 返回键回到选台",0).show();
        }catch(RuntimeException unavailable){
            closePage();
            try{startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW,url));}
            catch(RuntimeException e){pane.setVisibility(View.VISIBLE);Toast.makeText(this,"系统无法打开官网",0).show();}
        }
    }
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        screen=new FrameLayout(this);
        screen.setFocusable(true);screen.setFocusableInTouchMode(true);
        screen.setBackgroundColor(0xff081327);
        setContentView(screen);screen.requestFocus();
        status=text(17,0xffffffff);status.setBackgroundColor(0xdf0a1930);
        screen.addView(status,new FrameLayout.LayoutParams(-2,dp(55),Gravity.END|Gravity.BOTTOM));
        pane=new LinearLayout(this);pane.setOrientation(LinearLayout.VERTICAL);
        pane.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,new int[]{0xf21a3653,0xf509172b}));
        title=text(24,0xff97e8ff);pane.addView(title,-1,dp(70));
        channels=text(18,0xffe7efff);channels.setLineSpacing(dp(12),1);
        pane.addView(channels,new LinearLayout.LayoutParams(-1,0,1));
        guide=text(14,0xffbfccdf);guide.setText("左右分类    上下选台    确定播放\n菜单收藏    返回收起");
        pane.addView(guide,-1,dp(76));
        screen.addView(pane,new FrameLayout.LayoutParams(dp(354),-1,Gravity.START));
        try {read();} catch(IOException e){status.setText("频道表无法读取");}
        pages();
        playing=stations.get(getPreferences(0).getString("last",""));
        if(playing==null && !stations.isEmpty())playing=stations.values().iterator().next();
        list(true);pane.setVisibility(View.GONE);
    }
    private void list(boolean locate){
        visible.clear();
        for(Station st:stations.values())if(group==0 || group==1 && favorite(st) || groups.get(group).equals(st.group))visible.add(st);
        if(locate)row=Math.max(0,visible.indexOf(playing));
        row=Math.max(0,Math.min(row,visible.size()-1));
        title.setText("‹   "+groups.get(group)+"   ›     "+(visible.isEmpty()?0:row+1)+" / "+visible.size());
        int count=Math.max(4,(getResources().getDisplayMetrics().heightPixels-dp(150))/dp(42));
        int first=Math.max(0,Math.min(row-count/2,visible.size()-count));
        android.text.SpannableStringBuilder out=new android.text.SpannableStringBuilder();
        for(int i=first;i<Math.min(visible.size(),first+count);i++){
            Station st=visible.get(i);
            int mark=out.length();
            out.append(i==row?"▶  ":"     ").append(st.name).append(favorite(st)?"  ★":"").append(st==playing?"   ·  正在看":"").append("\n");
            if(i==row)out.setSpan(new android.text.style.ForegroundColorSpan(0xffffd781),mark,out.length(),33);
        }
        channels.setText(visible.isEmpty()?"按菜单键收藏喜欢的频道":out);
    }
    private void stop(){
        version++;
        handler.removeCallbacksAndMessages(null);
        if(video!=null){video.stopPlayback();screen.removeView(video);video=null;}
    }
    private void select(Station st){
        if(st==null)return;
        if(st.page){page(st);return;}
        playing=st; attempt=0;
        route=Math.floorMod(getPreferences(0).getInt("line/"+st.name,0),st.urls.size());
        pane.setVisibility(View.GONE); tune();
    }
    private void retry(){
        if(!active||playing==null)return;
        if(++attempt>=Math.max(2,playing.urls.size())){
            stop();status.setVisibility(View.VISIBLE);status.setText("暂时无法播放，按确定重试或换台");
            group=0;list(true);pane.setVisibility(View.VISIBLE);return;
        }
        route=(route+1)%playing.urls.size();tune();
    }
    private void tune(){
        stop();
        if(!active || playing==null)return;
        int session=version;
        rendered=false;
        status.setVisibility(View.VISIBLE);
        status.setText(playing.name+"  ·  正在连接 "+(route+1)+"/"+playing.urls.size());
        video=new VideoView(this);
        video.setFocusable(false);video.setFocusableInTouchMode(false);
        screen.addView(video,0,new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER));
        video.setOnErrorListener((p,w,e)->{if(session==version)handler.post(()->{if(session==version)retry();});return true;});
        video.setOnInfoListener((p,w,e)->{
            if(session!=version)return true;
            if(w==MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START){
                rendered=true;
                handler.removeCallbacks(timeout);
                getPreferences(0).edit().putString("last",playing.name).putInt("line/"+playing.name,route).apply();
                status.setText(playing.name+"  ·  "+p.getVideoHeight()+"p    确定选台");
                stalled=0;lastPosition=-1;handler.postDelayed(hide,4200);handler.postDelayed(watch,2000);
            }else if(w==MediaPlayer.MEDIA_INFO_BUFFERING_START){
                handler.removeCallbacks(timeout);handler.postDelayed(timeout,12000);
            }else if(w==MediaPlayer.MEDIA_INFO_BUFFERING_END && rendered && p.isPlaying() && p.getVideoWidth()>0){
                handler.removeCallbacks(timeout);
            }
            return true;
        });
        video.setOnCompletionListener(p->{if(session==version)retry();});
        handler.postDelayed(timeout,15000);
        video.setVideoURI(Uri.parse(playing.urls.get(route)));video.start();
    }
    @Override protected void onResume(){super.onResume();active=true;select(playing);}
    @Override protected void onPause(){active=false;closePage();stop();super.onPause();}
    @Override public boolean dispatchKeyEvent(KeyEvent e){
        int k=e.getKeyCode();
        if(browser!=null){
            if(k==KeyEvent.KEYCODE_BACK){
                if(e.getAction()==KeyEvent.ACTION_UP){closePage();tune();list(false);pane.setVisibility(View.VISIBLE);}
                return true;
            }
            return super.dispatchKeyEvent(e);
        }
        boolean menu=pane.getVisibility()==View.VISIBLE;
        boolean up=k==19 || k==KeyEvent.KEYCODE_CHANNEL_UP, down=k==20 || k==KeyEvent.KEYCODE_CHANNEL_DOWN;
        if(!(up||down||k==21||k==22||k==23||k==66||k==82||k==4))return super.dispatchKeyEvent(e);
        if(e.getAction()!=0 || e.getRepeatCount()>0 && !menu)return true;
        if(k==4){if(menu && video!=null){group=0;list(true);pane.setVisibility(View.GONE);}else finish();return true;}
        if(k==82 && e.getRepeatCount()==0){
            Station st=menu?(visible.isEmpty()?null:visible.get(row)):playing;
            if(st!=null){
                boolean add=!favorite(st);getPreferences(0).edit().putBoolean("fav/"+st.name,add).apply();
                Toast.makeText(this,add?"已收藏":"已取消收藏",Toast.LENGTH_SHORT).show();list(false);
            }
        } else if(up||down){
            if(!visible.isEmpty()){
                row=Math.floorMod(row+(up?-1:1),visible.size());
                if(!menu && !visible.get(row).page)select(visible.get(row));else {list(false);pane.setVisibility(View.VISIBLE);}
            }
        }else if(k==21||k==22){
            group=Math.floorMod(group+(k==21?-1:1),groups.size());row=0;list(false);pane.setVisibility(View.VISIBLE);
        }else if(k==23||k==66){
            if(!menu){list(true);pane.setVisibility(View.VISIBLE);}
            else if(!visible.isEmpty() && e.getRepeatCount()==0)select(visible.get(row));
        }
        return true;
    }
}
