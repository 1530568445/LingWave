package app.lingwave.viewer;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.media.*;
import android.media.projection.*;
import android.os.*;
import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicReference;

public final class Playback extends Service {
    interface Sink {
        void connected();
        void pcm(byte[] bytes);
        void broken(String message);
    }
    static final AtomicReference<Sink> current=new AtomicReference<>();
    static final String STOP="app.lingwave.viewer.STOP";
    private volatile boolean live;
    private volatile AudioRecord recorder;
    private MediaProjection mp;
    private Sink sink;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final MediaProjection.Callback cb=new MediaProjection.Callback(){
        @Override public void onStop(){fail("已停止系统音频共享");}
    };
    @Override public IBinder onBind(Intent i){return null;}
    private void fail(String msg){
        main.post(()->{
            if(sink!=null && current.compareAndSet(sink,null))sink.broken(msg);
            stopSelf();
        });
    }
    @Override public int onStartCommand(Intent intent,int flags,int startId) {
        if(intent==null||STOP.equals(intent.getAction())) {fail("已停止采集播放声音");return START_NOT_STICKY;}
        sink=current.get();
        if(sink==null||live){stopSelf();return START_NOT_STICKY;}
        try {
            NotificationManager nm=getSystemService(NotificationManager.class);
            nm.createNotificationChannel(new NotificationChannel("live","播放音频翻译",NotificationManager.IMPORTANCE_LOW));
            PendingIntent stop=PendingIntent.getService(this,2,new Intent(this,Playback.class).setAction(STOP),
                    PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
            Notification n=new Notification.Builder(this,"live").setSmallIcon(R.drawable.mark)
                .setContentTitle("听译伴 · 双语字幕").setContentText("正在采集本应用的播放声音")
                .addAction(new Notification.Action.Builder(android.R.drawable.ic_media_pause,"停止",stop).build())
                .setOngoing(true).build();
            startForeground(24,n,ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
            if(checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED)throw new SecurityException();
            Intent ticket=intent.getParcelableExtra("ticket");
            if(ticket==null)throw new SecurityException();
            mp=getSystemService(MediaProjectionManager.class).getMediaProjection(Activity.RESULT_OK,ticket);
            if(mp==null)throw new SecurityException();
            mp.registerCallback(cb,main);
            AudioPlaybackCaptureConfiguration cap=new AudioPlaybackCaptureConfiguration.Builder(mp)
                .addMatchingUid(android.os.Process.myUid()).addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN).build();
            live=true;
            new Thread(()->readAudio(cap),"playback").start();
        }catch(Exception e){fail("无法获取播放声音授权，请在前台重试或改用本地视频。");}
        return START_NOT_STICKY;
    }
    private AudioRecord open(AudioPlaybackCaptureConfiguration cap,int rate,int mask) {
        AudioFormat format=new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(rate).setChannelMask(mask).build();
        int size=Math.max(rate*2/3,AudioRecord.getMinBufferSize(rate,mask,AudioFormat.ENCODING_PCM_16BIT)*3);
        return new AudioRecord.Builder().setAudioPlaybackCaptureConfig(cap).setAudioFormat(format)
                .setBufferSizeInBytes(size).build();
    }
    private void readAudio(AudioPlaybackCaptureConfiguration cap) {
        AudioRecord a=null;
        try {
            for(int[] f:new int[][]{{48000,AudioFormat.CHANNEL_IN_STEREO},{16000,AudioFormat.CHANNEL_IN_MONO}}) {
                try {
                    a=open(cap,f[0],f[1]);
                    if(a.getState()==AudioRecord.STATE_INITIALIZED)break;
                }catch(IllegalArgumentException|UnsupportedOperationException ignored){}
                if(a!=null)a.release();a=null;
            }
            if(a==null)throw new IllegalStateException();
            recorder=a;
            if(!live||sink!=current.get())return;
            Pcm p=new Pcm(frame->{if(live&&sink==current.get())sink.pcm(frame);});
            p.reset(a.getSampleRate(),a.getChannelCount());
            byte[] b=new byte[a.getSampleRate()*a.getChannelCount()*2/50];
            a.startRecording();
            if(a.getRecordingState()!=AudioRecord.RECORDSTATE_RECORDING)throw new IllegalStateException();
            main.post(()->{if(live&&sink==current.get())sink.connected();});
            while(live&&sink==current.get()) {
                int len=a.read(b,0,b.length,AudioRecord.READ_BLOCKING);
                if(len<0)throw new IllegalStateException();
                if(len>0)p.feed(ByteBuffer.wrap(b,0,len));
            }
        }catch(Exception e){if(live)fail("设备未提供可采集的播放音频，可选择本地视频。");}
        finally{
            recorder=null;
            if(a!=null){try{a.stop();}catch(Exception ignored){} a.release();}
        }
    }
    @Override public void onDestroy(){
        live=false;
        AudioRecord r=recorder;
        if(r!=null)try{r.stop();}catch(Exception ignored){}
        if(mp!=null){mp.unregisterCallback(cb);mp.stop();mp=null;}
        if(sink!=null&&current.compareAndSet(sink,null))sink.broken("系统已结束音频采集");
        stopForeground(STOP_FOREGROUND_REMOVE);super.onDestroy();
    }
}
