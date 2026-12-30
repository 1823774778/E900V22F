package com.e900v22f.suite;

import android.content.Context;
import android.provider.Settings;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Model output can only select a named proposal. Values, targets and UI come from this table. */
enum VoiceSettings {
    CLOCK24("使用24小时制","24小时制|二十四小时制|全天制",Settings.System.TIME_12_24,"24",false),
    CLOCK12("使用12小时制","12小时制|十二小时制|上下午制",Settings.System.TIME_12_24,"12",false),
    SOUND_ON("开启按键音","按键音|按键声|触摸音",Settings.System.SOUND_EFFECTS_ENABLED,"1",false),
    SOUND_OFF("关闭按键音","按键音|按键声|触摸音",Settings.System.SOUND_EFFECTS_ENABLED,"0",false),
    TIME_ON("启用网络自动校时","自动校时|自动时间|网络时间|自动对时",Settings.Global.AUTO_TIME,"1",true),
    TIME_OFF("关闭网络自动校时","自动校时|自动时间|网络时间|自动对时",Settings.Global.AUTO_TIME,"0",true),
    SAVER_ON("启用屏保","屏保|屏幕保护","screensaver_enabled","1",true),
    SAVER_OFF("关闭屏保","屏保|屏幕保护","screensaver_enabled","0",true);

    final String title, topic, key, value;
    final boolean privileged;
    VoiceSettings(String title,String topic,String key,String value,boolean privileged) {
        this.title=title;this.topic=topic;this.key=key;this.value=value;this.privileged=privileged;
    }
    static String clean(String text){
        return VoiceCommand.normalize(text).replaceFirst("^(?:你好|语音助手)?(?:请你|请)?(?:帮我|给我|替我)?","")
                .replaceFirst("(一下|吧)$","");
    }
    static boolean eligible(String q) {
        if(q.isEmpty() || q.length()>40 || VoiceCommand.blocked(q) || q.matches(".*(不|别|如何|怎么|吗|什么|为什么|知道|和|或者|还是|能否|[<>]).*")) return false;
        if(q.matches(".*(开|启用).*(关|停用|取消).*|.*(关|停用|取消).*(开|启用).*"))return false;
        return q.matches(".*(开|关|启用|停用|禁用|改|换|使用|设置|调|取消|切|静音|改成).*")
                && q.matches(".*(小时|时间|按键|触摸音|屏幕保护|屏保|校时|对时|上下午).*");
    }
    static VoiceSettings direct(String q) {
        if(!eligible(q))return null;
        for(VoiceSettings option:values()){
            String verb=option==CLOCK12||option==CLOCK24?"切换到|切换为|使用|换成|改为|改成|调成|设为|设置为|设置成|开启":
                    option.value.equals("1")?"开启|打开|启用|开":"关闭|关掉|停用|禁用|取消|关";
            if(q.matches("(?:把|将)?(?:系统|时间|时钟)?(?:(?:"+verb+")(?:系统)?(?:"+option.topic+")|(?:"+option.topic+")(?:"+verb+"))"))
                return option;
        }
        return null;
    }
    static String prompt(String q){
        return "选一项只答编号：1用24小时制2用12小时制3开按键音4关按键音5开自动校时6关自动校时7开屏保8关屏保0其他。"+q;
    }
    static VoiceSettings proposal(String q,String reply){
        if(!eligible(q))return null;
        Matcher m=Pattern.compile("([1-8])[。.]?").matcher(reply.trim());
        if(!m.matches())return null;
        VoiceSettings option=values()[Integer.parseInt(m.group(1))-1];
        if(!q.matches(".*("+option.topic+").*"))return null;
        for(VoiceSettings other:values())if(!other.key.equals(option.key) && q.matches(".*("+other.topic+").*"))return null;
        if(option.value.equals("1")&&q.matches(".*(关|停用|禁用|取消|静音).*"))return null;
        if(option.value.equals("0")&&q.matches(".*(开|启用).*"))return null;
        return option;
    }
    boolean apply(Context c){
        try {
            android.content.ContentResolver r=c.getContentResolver();
            if(!privileged)return Settings.System.putString(r,key,value)&&value.equals(Settings.System.getString(r,key));
            if(!SystemRoutes.secure(c))return false;
            if(this==TIME_ON||this==TIME_OFF)return Settings.Global.putString(r,key,value)&&value.equals(Settings.Global.getString(r,key));
            return Settings.Secure.putString(r,key,value)&&value.equals(Settings.Secure.getString(r,key));
        }catch(RuntimeException unavailable){return false;}
    }
}
