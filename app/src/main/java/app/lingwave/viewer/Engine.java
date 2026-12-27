package app.lingwave.viewer;

import android.content.Context;
import android.os.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.*;
import org.json.*;
import org.vosk.Model;
import org.vosk.Recognizer;
import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.common.model.DownloadConditions;
import com.google.mlkit.nl.translate.*;

abstract class Engine {
    interface Ui {
        void ready();
        void note(String message);
        void line(String id,long start,long end,String en,String zh,boolean done);
        void ended(String message);
    }
    final Ui ui;
    final Handler main=new Handler(Looper.getMainLooper());
    volatile boolean stopped,ready,finishing;
    volatile long now;
    Engine(Ui ui){this.ui=ui;}
    abstract void start();
    abstract void put(byte[] b,long ms);
    abstract void finish();
    abstract void close();
    void announce(String s){main.post(()->{if(!stopped)ui.note(s);});}
    void online(){main.post(()->{if(!stopped&&!finishing){ready=true;ui.ready();}});}
    void end(String msg){main.post(()->{if(!stopped)ui.ended(msg);});}
    void emit(String id,long from,long to,String en,String zh,boolean complete) {
        main.post(()->{if(!stopped) ui.line(id,Math.max(0,from),Math.max(from+100,to),en,zh,complete);});
    }
}

final class Local extends Engine {
    private final Context ctx;
    // Keep headroom for decoder bursts while the UI pauses a local file.
    // Each frame holds 100 ms of mono PCM. The hard limit is 640 kB.
    final ArrayBlockingQueue<byte[]> frames=new ArrayBlockingQueue<>(200);
    boolean needsRest(boolean held) {
        return AudioPace.hold(frames.size(),held);
    }
    private Thread worker;
    private static Model english;
    private static synchronized Model load(Context ctx) throws Exception {
        if(english!=null) return english;
        File dir=new File(ctx.getFilesDir(),"en015");
        File ok=new File(dir,".ok");
        if(!ok.isFile()) {
            if(!dir.isDirectory()&&!dir.mkdirs()) throw new IOException();
            String prefix="vosk-model-small-en-us-0.15/";
            try(ZipInputStream z=new ZipInputStream(new BufferedInputStream(ctx.getAssets().open("en.zip")))){
                ZipEntry e;
                byte[] buf=new byte[65536];
                while((e=z.getNextEntry())!=null) {
                    if(!e.getName().startsWith(prefix)||e.isDirectory())continue;
                    File f=new File(dir,e.getName().substring(prefix.length()));
                    if(!f.getCanonicalPath().startsWith(dir.getCanonicalPath()+File.separator)) throw new IOException();
                    File parent=f.getParentFile();
                    if(parent!=null)parent.mkdirs();
                    try(OutputStream o=new BufferedOutputStream(new FileOutputStream(f))){
                        int r;while((r=z.read(buf))!=-1)o.write(buf,0,r);
                    }
                }
            }
            if(!new File(dir,"am/final.mdl").isFile()) throw new IOException();
            ok.createNewFile();
        }
        try { english=new Model(dir.getAbsolutePath()); }
        catch(Exception e){ok.delete();throw e;}
        return english;
    }
    Local(Context ctx,Ui u){super(u);this.ctx=ctx.getApplicationContext();}
    @Override void start(){ worker=new Thread(this::decode,"local-english"); worker.start(); }
    @Override void put(byte[] pcm,long ms) {
        if(stopped||finishing||!ready)return;
        now=ms;
        if(!frames.offer(pcm)) {
            ready=false;
            end("手机处理速度跟不上播放，请暂停后重试或切换云端。");
        }
    }
    @Override void finish(){finishing=true;}
    @Override void close(){stopped=true;frames.clear();if(worker!=null)worker.interrupt();}
    private int lineNo=0;
    private long anchor=-1,previewAt=-1;
    private String pendingEn="",pendingZh="";
    private void accept(Translator t,String en,long at,boolean done)throws Exception {
        if(en.isEmpty())return;
        if(anchor<0)anchor=Math.max(0,at-650);
        String id="local"+lineNo;
        if(!done)emit(id,anchor,at,en,pendingZh,false);
        if(done||((previewAt<0||at-previewAt>=900)&&frames.size()<8&&en.indexOf(' ')>0)) {
            if(!en.equals(pendingEn)){
                pendingZh=Tasks.await(t.translate(en),35,TimeUnit.SECONDS);
                pendingEn=en;previewAt=at;
            }
            emit(id,anchor,at,en,pendingZh,done);
            if(done){lineNo++;anchor=previewAt=-1;pendingEn=pendingZh="";}
        }
    }
    private void decode() {
        Translator tr=null;
        String reason="无法初始化英文识别，请检查手机可用空间。";
        try {
            announce("正在准备英文语音模型…");
            Model m=load(ctx);
            if(stopped)return;
            reason="英中语言包下载失败。请检查网络和 Google 服务，或使用云端同传。";
            announce("正在准备英中语言包，首次使用需要联网…");
            tr=Translation.getClient(new TranslatorOptions.Builder().setSourceLanguage(TranslateLanguage.ENGLISH)
                    .setTargetLanguage(TranslateLanguage.CHINESE).build());
            DownloadConditions download=new DownloadConditions.Builder().build();
            com.google.android.gms.tasks.Task<Void> pack=null;
            for(int attempt=1;attempt<=3&&!stopped;attempt++){
                // Avoid starting multiple parallel downloads on a slow connection.
                if(pack==null||pack.isComplete()&&!pack.isSuccessful())pack=tr.downloadModelIfNeeded(download);
                try{
                    Tasks.await(pack,90,TimeUnit.SECONDS);
                    break;
                }catch(TimeoutException|ExecutionException problem){
                    if(attempt==3)throw problem;
                    announce("英中语言包尚未就绪，正在重试（"+(attempt+1)+"/3）… 可点取消准备");
                    Thread.sleep(2000);
                }
            }
            if(stopped)return;
            // ML Kit initializes its runtime on the first sentence. Finish this
            // before starting playback so it cannot block live speech recognition.
            announce("正在启动本机翻译，准备好后将自动播放…");
            reason="英中语言包启动失败，请检查可用内存后重试。";
            Tasks.await(tr.translate("Hello."),60,TimeUnit.SECONDS);
            if(stopped)return;
            reason="本机翻译中断，重新开始可继续。";
            try(Recognizer r=new Recognizer(m,16000f)){
                online();
                SpeechPause pauses=new SpeechPause();
                int batch=0;
                long at=0;
                while(!stopped) {
                    byte[] b=frames.poll(180,TimeUnit.MILLISECONDS);
                    if(b==null) {if(finishing)break;continue;}
                    at=Math.max(0,now-frames.size()*100L);
                    boolean complete=r.acceptWaveForm(b,b.length);
                    batch++;
                    if(complete||pauses.boundary(b)) {
                        String data=complete?r.getResult():r.getFinalResult();
                        accept(tr,new JSONObject(data).optString("text").trim(),at,true);
                        if(!complete) r.reset();
                        pauses.reset();
                        batch=0;
                    } else if(batch%3==0) {
                        accept(tr,new JSONObject(r.getPartialResult()).optString("partial").trim(),at,false);
                    }
                }
                if(!stopped) {
                    accept(tr,new JSONObject(r.getFinalResult()).optString("text").trim(),at,true);
                    end("本次翻译已完成");
                }
            }
        }catch(InterruptedException cancelled){Thread.currentThread().interrupt();}
        catch(Exception|LinkageError e){if(!stopped)end(reason);}
        finally{if(tr!=null)tr.close();}
    }
}
