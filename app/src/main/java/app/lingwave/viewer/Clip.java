package app.lingwave.viewer;

import java.util.*;
import java.util.regex.*;

final class Clip {
    final String id;
    final int start;
    private Clip(String id, int start) { this.id = id; this.start = start; }
    private static final String HOST = "(?:www\\.|m\\.|music\\.)?(?:youtube\\.com|youtube-nocookie\\.com)";
    private static final Pattern URL = Pattern.compile("(?i)(?:^|[\\s（(【：:])(?:https?://)?(youtu\\.be|"+HOST+")(/[^\\s<>()，。】）]*)");
    static Clip parse(String input) {
        if(input==null || input.length()>8192) return null;
        Matcher m=URL.matcher(input.trim());
        while(m.find()) {
            String path=m.group(2);
            String id=null;
            if(m.group(1).equalsIgnoreCase("youtu.be")) id=path.substring(1).split("[?&#/]",2)[0];
            else if(path.startsWith("/watch?")) {
                Matcher v=Pattern.compile("[?&]v=([A-Za-z0-9_-]{11})(?=&|#|$)").matcher(path);
                if(v.find()) id=v.group(1);
            } else if(path.matches("/(shorts|live|embed)/.+")) id=path.substring(path.indexOf('/',1)+1).split("[?&#/]",2)[0];
            if(id==null || !id.matches("[A-Za-z0-9_-]{11}")) continue;
            long t=0;
            Matcher a=Pattern.compile("[?&#](?:t|start)=([0-9hms]{1,14})(?=&|#|$)").matcher(path);
            if(a.find()) {
                Matcher b=Pattern.compile("(\\d{1,6})([hms]?)").matcher(a.group(1));
                while(b.find()) t+=Integer.parseInt(b.group(1))*("h".equals(b.group(2))?3600L:"m".equals(b.group(2))?60L:1L);
            }
            return new Clip(id, (int)Math.min(604800,Math.max(0,t)));
        }
        return null;
    }
    static String time(long ms) {
        long s=Math.max(0,ms)/1000;
        return String.format(Locale.ROOT,"%02d:%02d:%02d",s/3600,s/60%60,s%60);
    }
    static String stamp(long ms) {
        return time(ms)+String.format(Locale.ROOT,",%03d", Math.max(0,ms)%1000);
    }
    static String cue(int i,long start,long end,String en,String zh) {
        return i+"\n"+stamp(start)+" --> "+stamp(Math.max(start+1,end))+"\n"+
            (zh.trim().isEmpty()?"":zh.trim()+"\n")+(en.trim().isEmpty()?"":en.trim()+"\n")+"\n";
    }
}
