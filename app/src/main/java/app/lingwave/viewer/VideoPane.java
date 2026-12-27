package app.lingwave.viewer;

import android.app.Activity;
import android.content.*;
import android.graphics.Color;
import android.net.Uri;
import android.view.*;
import android.webkit.*;
import android.widget.*;
import androidx.media3.common.*;
import androidx.media3.common.audio.AudioProcessor;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.*;
import androidx.media3.exoplayer.audio.*;
import androidx.media3.ui.PlayerView;
import java.nio.ByteBuffer;
import java.util.Locale;
import org.json.JSONArray;

@UnstableApi
final class VideoPane extends FrameLayout {
    interface Events {
        void data(byte[] pcm);
        void seeked();
        void error(String msg);
        void finished();
        void played();
    }
    volatile Events events;
    ExoPlayer exo;
    PlayerView surface;
    WebView web;
    Clip clip;
    Uri file;
    String activeId="";
    long position,prevTick;
    boolean playing,ytReady;
    int lastState=-2;
    String lastError="";
    volatile int serial=0;
    final Activity owner;
    VideoPane(Activity c,Events e){super(c);owner=c;events=e;setBackgroundColor(Color.BLACK);}
    boolean youtube(){return web!=null;}
    boolean loaded(){return exo!=null||web!=null;}
    private final class Tap implements TeeAudioProcessor.AudioBufferSink {
        final int generation;
        final Pcm pcm=new Pcm(b->{if(events!=null)events.data(b);});
        boolean valid;
        Tap(int gen){generation=gen;}
        @Override public void flush(int hz,int count,int encoding){
            valid=encoding==C.ENCODING_PCM_16BIT; pcm.reset(hz,count);
        }
        @Override public void handleBuffer(ByteBuffer buffer){
            if(valid&&generation==serial)pcm.feed(buffer);
        }
    }
    void local(Uri uri) {
        release();
        file=uri;
        int gen=serial;
        surface=new PlayerView(owner);
        surface.setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING);
        DefaultRenderersFactory rf=new DefaultRenderersFactory(owner){
            private AudioSink custom(Context context) {
                return new DefaultAudioSink.Builder(context).setEnableFloatOutput(false)
                     .setAudioProcessors(new AudioProcessor[]{new TeeAudioProcessor(new Tap(gen))}).build();
            }
            protected AudioSink buildAudioSink(Context c,boolean f,boolean p){return custom(c);}
            protected AudioSink buildAudioSink(Context c,boolean f,boolean p,boolean o){return custom(c);}
        };
        exo=new ExoPlayer.Builder(owner,rf).build();
        exo.setAudioAttributes(androidx.media3.common.AudioAttributes.DEFAULT,true);
        surface.setPlayer(exo);addView(surface,new LayoutParams(-1,-1));
        exo.addListener(new Player.Listener(){
            @Override public void onIsPlayingChanged(boolean v){
                if(gen!=serial)return;
                playing=v;if(v)events.played();
            }
            @Override public void onPlaybackStateChanged(int state){
                if(gen==serial&&state==Player.STATE_ENDED)events.finished();
            }
            @Override public void onPlayerError(PlaybackException e){
                if(gen==serial)events.error("无法播放，请尝试 H.264 视频、AAC 音轨的 MP4 文件。");
            }
            @Override public void onPositionDiscontinuity(Player.PositionInfo oldPos,Player.PositionInfo newPos,int reason){
                if(gen==serial&&reason==Player.DISCONTINUITY_REASON_SEEK){
                    position=newPos.positionMs;events.seeked();
                }
            }
        });
        exo.setMediaItem(MediaItem.fromUri(uri));exo.prepare();
    }
    @android.annotation.SuppressLint("SetJavaScriptEnabled")
    void remote(Clip c) {
        release();clip=c;activeId=c.id;position=c.start*1000L;
        web=new WebView(owner);
        web.setBackgroundColor(Color.BLACK);
        WebSettings s=web.getSettings();
        s.setJavaScriptEnabled(true);s.setDomStorageEnabled(true);
        s.setAllowContentAccess(false);s.setAllowFileAccess(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setMediaPlaybackRequiresUserGesture(false);
        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient(){
            @Override public boolean shouldOverrideUrlLoading(WebView v,WebResourceRequest r){
                if(!r.isForMainFrame())return false;
                Uri u=r.getUrl();
                if(r.hasGesture()&&"https".equals(u.getScheme())){
                    try{owner.startActivity(new Intent(Intent.ACTION_VIEW,u));}catch(ActivityNotFoundException ignore){}
                }
                return true;
            }
            @Override public void onReceivedError(WebView v,WebResourceRequest r,WebResourceError e){
                if(r.isForMainFrame())events.error("无法访问 YouTube，请检查网络或改用本地视频。");
            }
        });
        addView(web,new LayoutParams(-1,-1));
        String origin="https://"+owner.getPackageName().toLowerCase(Locale.ROOT);
        String html="<!doctype html><html><head><meta name='viewport' content='width=device-width,initial-scale=1'>"
            +"<meta name='referrer' content='strict-origin-when-cross-origin'>"
            +"<style>*{margin:0;border:0}html,body,#yt{width:100%;height:100%;background:#000;overflow:hidden}</style></head>"
            +"<body><div id='yt'></div><script>var pl,ok=false,err=0;"
            +"function onYouTubeIframeAPIReady(){pl=new YT.Player('yt',{width:'100%',height:'100%',videoId:'"+c.id
            +"',playerVars:{origin:'"+origin+"',playsinline:1,start:"+c.start+",fs:0,controls:1},events:{"
            +"onReady:function(){ok=true},onError:function(e){err=e.data}}})}"
            +"function statusNow(){return [ok?pl.getPlayerState():-1,ok?Math.round(pl.getCurrentTime()*1000):0,"
            +"err,ok,ok&&pl.getVideoData?((pl.getVideoData()||{}).video_id||''):'']}</script>"
            +"<script src='https://www.youtube.com/iframe_api'></script></body></html>";
        web.loadDataWithBaseURL(origin+"/",html,"text/html","UTF-8",null);
        int at=serial;
        postDelayed(()->{if(serial==at&&!ytReady&&lastError.isEmpty())events.error("YouTube 加载较慢，请检查网络或换一个可嵌入的视频。");},22000);
    }
    void tick(){
        if(exo!=null){position=exo.getCurrentPosition();return;}
        WebView w=web;if(w==null)return;
        w.evaluateJavascript("typeof statusNow==='function'?statusNow():null",v->{
            if(w!=web||v==null||v.equals("null"))return;
            try {
                JSONArray a=new JSONArray(v);
                int code=a.optInt(2);ytReady=a.optBoolean(3);
                if(code!=0){
                    if(!lastError.equals(""+code)){
                        lastError=""+code;
                        events.error("YouTube 播放错误 "+code+"。请检查网络或换一个允许嵌入的视频。");
                    }
                    return;
                }
                if(!ytReady)return;
                int st=a.getInt(0);
                long t=a.optLong(1),wall=android.os.SystemClock.elapsedRealtime();
                String id=a.optString(4);
                if(!id.isEmpty()&&!id.equals(activeId)){
                    activeId=id;events.error("播放内容已切换，已停止翻译。请重新打开目标视频。");
                }
                boolean jumped=prevTick>0&&st>=0&&lastState>=0&&
                    (t<position-1200||t-position>(wall-prevTick)*2+1550);
                position=t;prevTick=wall;playing=st==1;
                int prev=lastState;lastState=st;
                if(jumped)events.seeked();
                if(st==0&&prev!=0)events.finished();
                if(st==1&&prev!=1)events.played();
            }catch(Exception ignored){}
        });
    }
    void play(){
        if(exo!=null){if(exo.getPlaybackState()==Player.STATE_ENDED)exo.seekTo(0);exo.play();}
        if(web!=null)web.evaluateJavascript("if(window.ok)pl.playVideo()",null);
    }
    void pause(){
        if(exo!=null)exo.pause();
        if(web!=null)web.evaluateJavascript("if(window.ok)pl.pauseVideo()",null);
        playing=false;
    }
    void jump(long t){
        if(exo!=null)exo.seekTo(Math.max(0,t));
        if(web!=null)web.evaluateJavascript("if(window.ok)pl.seekTo("+Math.max(0,t)/1000.0+",true)",null);
    }
    void release(){
        serial++;
        if(exo!=null){surface.setPlayer(null);exo.release();exo=null;surface=null;}
        if(web!=null){WebView w=web;web=null;removeView(w);w.stopLoading();w.destroy();}
        removeAllViews();playing=ytReady=false;position=prevTick=0;clip=null;file=null;lastState=-2;lastError="";
    }
}
