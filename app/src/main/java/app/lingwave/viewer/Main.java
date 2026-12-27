package app.lingwave.viewer;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.*;
import android.text.TextUtils;
import android.text.InputType;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;
import androidx.media3.common.util.UnstableApi;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;


@UnstableApi
public final class Main extends Activity implements VideoPane.Events,Playback.Sink {
    static final int PICK=61, AUDIO=62, PROJECTION=63, EXPORT=64;
    static final int BG=0xfff7f8f5, INK=0xff112f2d, TEAL=0xff006c61, SOFT=0xffe0f2e9,
        DIM=0xff506460, WHITE=Color.WHITE, CARD=0xff103e3b, MINT=0xffadf5ce;
    static final int FULL=-1,AUTO=-2;
    final Handler h=new Handler(Looper.getMainLooper());
    LinearLayout root,bar,body,reader,empty;
    FrameLayout stage;
    ScrollView scroll;
    VideoPane video;
    EditText link;
    TextView previous;
    TextView mode,title,zh,en,state,clock,go,history,export;
    String host="",token="",name="",pendingExport="";
    boolean cloud,terms=true,foreground,waiting,ending,streaming,wide,heldForSpeech;
    int epoch,segment;
    volatile Engine engine;
    volatile boolean accepting;
    volatile long now,lastSignal;
    long sincePlay;
    String lastKey="";
    final LinkedHashMap<String,Row> rows=new LinkedHashMap<>();
    static final class Row {
        String en="",zh="";long start,end;boolean done;
    }
    final Runnable ticker=new Runnable(){
        @Override public void run(){
            if(!foreground)return;
            if(video.loaded()) {
                video.tick();now=video.position;
                clock.setText(Clip.time(now));
                // Only resume pauses made by this guard, never ordinary user pauses.
                if(engine instanceof Local && video.exo!=null && streaming && !ending) {
                    boolean slow=((Local)engine).needsRest(heldForSpeech);
                    if(heldForSpeech && !slow) {
                        heldForSpeech=false;
                        accepting=true;
                        video.play();
                    } else if(slow && video.playing) {
                        heldForSpeech=true;
                        video.pause();
                    }
                    if(heldForSpeech)state.setText("正在同步字幕，稍后自动继续播放…");
                }
                accepting=streaming&&!ending&&(video.exo!=null?video.exo.getPlayWhenReady():video.playing);
                long t=SystemClock.elapsedRealtime();
                if(!accepting)sincePlay=t;
                else if(t-Math.max(sincePlay,lastSignal)>12000) {
                    if(video.youtube())stopAll("连续 12 秒未收到声音。请检查播放音量。若播放器限制采集，可改用本地文件。");
                    else if(cloud) stopAll("连续 12 秒未收到声音，已停止云端发送。请跳过静音片段后重新开始。");
                    else state.setText("暂时未检测到声音，播放到有声片段后会自动继续。");
                }
            }
            h.postDelayed(this,260);
        }
    };
    int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    void pad(View v,int x,int y){v.setPadding(dp(x),dp(y),dp(x),dp(y));}
    GradientDrawable shape(int color,int r){
        GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(r));return d;
    }
    LinearLayout box(boolean horizontal) {
        LinearLayout v=new LinearLayout(this);v.setOrientation(horizontal?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);
        if(horizontal)v.setGravity(Gravity.CENTER_VERTICAL);return v;
    }
    LinearLayout.LayoutParams lp(int w,int h,float f){return new LinearLayout.LayoutParams(w,h,f);}
    TextView text(String s,int sp,int color,boolean bold) {
        TextView t=new TextView(this);t.setText(s);t.setTextSize(sp);t.setTextColor(color);
        t.setIncludeFontPadding(false);t.setLineSpacing(dp(2),1);
        if(bold)t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }
    TextView btn(String s,boolean strong,View.OnClickListener l) {
        TextView t=text(s,15,strong?WHITE:TEAL,true);
        t.setBackground(shape(strong?TEAL:SOFT,14));t.setGravity(Gravity.CENTER);
        pad(t,14,10);t.setMinHeight(dp(46));t.setFocusable(true);t.setOnClickListener(l);
        t.setOnTouchListener((v,e)->{v.setAlpha(e.getAction()==MotionEvent.ACTION_DOWN ? 0.70f : 1f);return false;});
        return t;
    }
    EditText field(String hint) {
        EditText e=new EditText(this);e.setSingleLine(true);e.setTextSize(15);
        e.setHint(hint);e.setTextColor(INK);e.setHintTextColor(DIM);
        e.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        e.setBackground(shape(0xffeef2ef,12));pad(e,12,12);return e;
    }
    void space(LinearLayout parent,int n){
        boolean h=parent.getOrientation()==LinearLayout.HORIZONTAL;
        parent.addView(new Space(this),h?dp(n):1,h?1:dp(n));
    }
    void toast(String s){Toast.makeText(this,s,Toast.LENGTH_LONG).show();}
    void weights(LinearLayout parent,View a,View b){
        parent.addView(a,lp(0,AUTO,1));space(parent,10);parent.addView(b,lp(0,AUTO,1));
    }
    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        SharedPreferences pref=getSharedPreferences("ui",0);host=pref.getString("host","");terms=pref.getBoolean("terms",true);
        root=box(false);root.setBackgroundColor(BG);setContentView(root);
        root.setOnApplyWindowInsetsListener((v,i)->{
            v.setPadding(i.getSystemWindowInsetLeft(),i.getSystemWindowInsetTop(),i.getSystemWindowInsetRight(),i.getSystemWindowInsetBottom());
            return i;
        });
        bar=box(true);pad(bar,16,8);
        TextView brand=text("听译伴",22,INK,true);brand.setOnClickListener(v->{if(video.loaded())homeConfirm();});
        bar.addView(brand,lp(0,AUTO,1));
        mode=btn("本机翻译  ▾",false,v->settings());bar.addView(mode);
        root.addView(bar,FULL,AUTO);
        body=box(false);root.addView(body,lp(FULL,0,1));
        stage=new FrameLayout(this);video=new VideoPane(this,this);
        stage.addView(video,new FrameLayout.LayoutParams(FULL,FULL,Gravity.CENTER));
        body.addView(stage,FULL,dp(220));
        scroll=new ScrollView(this);scroll.setFillViewport(true);
        body.addView(scroll,lp(FULL,0,1));
        empty=box(false);pad(empty,18,6);
        LinearLayout sample=box(false);sample.setBackground(shape(CARD,23));pad(sample,20,22);
        LinearLayout line=box(true);line.addView(text("双语字幕示例",12,MINT,true),lp(0,AUTO,1));
        for(int n:new int[]{5,11,18,9,24,30,15,20,8,14,6}){
            View v=new View(this);v.setBackground(shape(MINT,2));line.addView(v,dp(3),dp(n));space(line,3);
        }
        sample.addView(line);space(sample,24);
        sample.addView(text("路由器连接不同的网络。",21,WHITE,true));
        space(sample,8);sample.addView(text("A router connects different networks.",16,0xffbdd8d2,false));
        empty.addView(sample);space(empty,24);
        empty.addView(text("YouTube 链接",17,INK,true));space(empty,10);
        LinearLayout input=box(true);link=field("粘贴视频分享链接");
        input.addView(link,lp(0,AUTO,1));space(input,8);
        input.addView(btn("粘贴",false,v->{
            ClipboardManager cm=getSystemService(ClipboardManager.class);
            ClipData clip=cm.getPrimaryClip();
            if(clip==null||clip.getItemCount()==0||clip.getItemAt(0).getText()==null){toast("剪贴板中没有文本");return;}
            link.setText(clip.getItemAt(0).getText());link.setSelection(link.length());
        }));
        link.setImeOptions(EditorInfo.IME_ACTION_GO);
        link.setOnEditorActionListener((v,a,k)->{if(a==EditorInfo.IME_ACTION_GO){openUrl();return true;}return false;});
        empty.addView(input);space(empty,12);
        empty.addView(btn("打开 YouTube 视频",true,v->openUrl()),FULL,AUTO);
        space(empty,12);empty.addView(btn("选择手机里的视频",false,v->pick()),FULL,AUTO);
        space(empty,20);empty.addView(text("也可以在 YouTube 的“分享”菜单中选择听译伴。",14,DIM,false));
        space(empty,10);empty.addView(text("本机模式首次使用需下载语言包。云端同传仅在你确认后发送音频。请使用有权处理的内容。",13,DIM,false));
        space(empty,22);
        reader=box(false);pad(reader,16,12);
        LinearLayout top=box(true);
        title=text("",14,INK,true);title.setSingleLine(true);title.setEllipsize(TextUtils.TruncateAt.END);
        top.addView(title,lp(0,AUTO,1));clock=text("00:00:00",13,TEAL,true);
        clock.setTypeface(Typeface.MONOSPACE);top.addView(clock);reader.addView(top);space(reader,10);
        LinearLayout sub=box(false);sub.setBackground(shape(CARD,18));pad(sub,18,18);
        previous=text("",14,0xffb8d6cd,false);previous.setMaxLines(2);previous.setEllipsize(TextUtils.TruncateAt.END);
        previous.setPadding(0,0,0,dp(11));previous.setVisibility(View.GONE);sub.addView(previous);
        zh=text("",21,WHITE,true);en=text("",16,0xffbfddd6,false);
        zh.setTextIsSelectable(true);en.setTextIsSelectable(true);
        sub.addView(zh);space(sub,8);sub.addView(en);reader.addView(sub);
        space(reader,10);state=text("",13,DIM,false);reader.addView(state);space(reader,12);
        go=btn("开始翻译",true,v->toggle());reader.addView(go,FULL,AUTO);space(reader,10);
        LinearLayout options=box(true);
        history=btn("字幕记录",false,v->showHistory());
        export=btn("导出 SRT",false,v->saveSrt());weights(options,history,export);reader.addView(options);
        space(reader,6);
        TextView change=text("更换视频",14,TEAL,true);change.setGravity(Gravity.CENTER);pad(change,12,14);
        change.setOnClickListener(v->homeConfirm());reader.addView(change,FULL,AUTO);
        show(false);incoming(getIntent());
    }
    void show(boolean watch) {
        scroll.removeAllViews();scroll.addView(watch?reader:empty,FULL,AUTO);
        stage.setVisibility(watch?View.VISIBLE:View.GONE);
        layout();scroll.scrollTo(0,0);
    }
    void layout() {
        Configuration c=getResources().getConfiguration();
        wide=video.loaded()&&c.orientation==Configuration.ORIENTATION_LANDSCAPE&&c.screenWidthDp>525;
        body.setOrientation(wide?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);
        int height=Math.max(200,Math.min(320,c.screenWidthDp*9/16));
        stage.setLayoutParams(wide?lp(0,FULL,1.4f):lp(FULL,dp(height),0));
        scroll.setLayoutParams(wide?lp(0,FULL,1):lp(FULL,0,1));
        bar.setVisibility(wide&&c.screenHeightDp<330?View.GONE:View.VISIBLE);
    }
    @Override public void onConfigurationChanged(Configuration c){super.onConfigurationChanged(c);layout();}
    void incoming(Intent i) {
        if(i==null||!Intent.ACTION_SEND.equals(i.getAction()))return;
        CharSequence s=i.getCharSequenceExtra(Intent.EXTRA_TEXT);
        if(s!=null&&Clip.parse(s.toString())!=null){link.setText(s);openUrl();return;}
        Uri u=i.getParcelableExtra(Intent.EXTRA_STREAM);
        if(u!=null&&"content".equals(u.getScheme())&&checkUriPermission(u,android.os.Process.myPid(),android.os.Process.myUid(),
            Intent.FLAG_GRANT_READ_URI_PERMISSION)==PackageManager.PERMISSION_GRANTED) openLocal(u);
        else if(s!=null)link.setText(s);
    }
    @Override public void onNewIntent(Intent i){
        super.onNewIntent(i);setIntent(i);
        if(video.loaded())new AlertDialog.Builder(this).setMessage("打开分享内容会清空当前字幕记录，是否继续？")
                .setPositiveButton("打开",(d,w)->{home();incoming(i);}).setNegativeButton("取消",null).show();
        else incoming(i);
    }
    void openUrl(){
        Clip c=Clip.parse(link.getText().toString());
        if(c==null){link.setError("请输入具体视频的 YouTube 或 youtu.be 链接");return;}
        name="YouTube  ·  "+c.id;video.remote(c);watch();
    }
    void pick(){
        Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("video/*");
        try{startActivityForResult(intent,PICK);}catch(ActivityNotFoundException e){toast("未找到系统文件选择器");}
    }
    void openLocal(Uri uri) {
        name="本地视频";
        try{
            try(android.database.Cursor q=getContentResolver().query(uri,new String[]{android.provider.OpenableColumns.DISPLAY_NAME},null,null,null)){
                if(q!=null&&q.moveToFirst()&&!q.isNull(0)) name=q.getString(0);
            }
            video.local(uri);watch();
        }catch(Exception e){video.release();show(false);toast("无法读取这个文件，请从手机文件管理器重新选择。");}
    }
    void watch(){
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(link.getWindowToken(),0);
        rows.clear();history.setText("字幕记录");lastKey="";now=0;title.setText(name);clock.setText("00:00:00");
        previous.setVisibility(View.GONE);zh.setText("准备好后，点击开始翻译");en.setText("英文原文会显示在这里");
        state.setText(video.youtube()?"仅采集此播放器允许共享的声音。":"直接读取播放音轨，使用耳机也能看字幕。");
        show(true);
    }
    void homeConfirm(){
        if(rows.isEmpty()&&engine==null&&!waiting){home();return;}
        new AlertDialog.Builder(this).setTitle("更换视频？").setMessage("未导出的字幕将被清空。")
            .setNegativeButton("取消",null).setPositiveButton("更换",(d,w)->home()).show();
    }
    void home(){stopAll("");video.release();rows.clear();link.setText("");show(false);}
    @Override public void onBackPressed(){if(video.loaded())homeConfirm();else super.onBackPressed();}

    void settings() {
        if(engine!=null||waiting){toast("请先停止当前翻译");return;}
        LinearLayout panel=box(false);pad(panel,20,10);
        RadioGroup modes=new RadioGroup(this);
        RadioButton a=new RadioButton(this),b=new RadioButton(this);
        a.setId(View.generateViewId());b.setId(View.generateViewId());
        a.setText("本机翻译  ·  免密钥");b.setText("千问实时同传  ·  按量计费");
        modes.addView(a);modes.addView(b);modes.check(cloud?b.getId():a.getId());panel.addView(modes);
        LinearLayout details=box(false);space(details,8);
        details.addView(text("使用百炼临时令牌。仅本次打开应用有效，不会写入手机存储。",13,DIM,false));
        space(details,8);
        EditText hst=field("百炼 API Host，不含 https://");hst.setText(host);details.addView(hst);
        space(details,8);EditText key=field("st- 开头的临时令牌");
        key.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        key.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);key.setSaveEnabled(false);
        key.setText(token);details.addView(key);space(details,8);
        CheckBox gloss=new CheckBox(this);gloss.setText("网络课程术语（路由、交换、子网等）");
        gloss.setChecked(terms);details.addView(gloss);
        panel.addView(details);
        TextView help=text("手机端用 Vosk 识别英语、ML Kit 翻译中文。首次使用需联网获取语言包，语音在手机上处理。",14,DIM,false);
        panel.addView(help);help.setVisibility(cloud?View.GONE:View.VISIBLE);details.setVisibility(cloud?View.VISIBLE:View.GONE);
        modes.setOnCheckedChangeListener((g,id)->{
            help.setVisibility(id==a.getId()?View.VISIBLE:View.GONE);
            details.setVisibility(id==a.getId()?View.GONE:View.VISIBLE);
        });
        ScrollView content=new ScrollView(this);content.addView(panel);
        AlertDialog dlg=new AlertDialog.Builder(this).setTitle("双语字幕设置").setView(content)
            .setPositiveButton("应用",null).setNegativeButton("取消",null).create();
        dlg.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dlg.show();
        dlg.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(v->{
            boolean use=modes.getCheckedRadioButtonId()==b.getId();
            String hn=hst.getText().toString().trim().toLowerCase(Locale.ROOT);
            String temp=key.getText().toString().trim();
            if(use&&!Cloud.validHost(hn)) {hst.setError("请填写北京或新加坡的工作空间 API Host");return;}
            if(use&&!temp.matches("st-[A-Za-z0-9._~-]{6,2048}")){key.setError("仅接受百炼临时令牌");return;}
            terms=gloss.isChecked();cloud=use;token=use?temp:"";
            if(use)host=hn;
            getSharedPreferences("ui",0).edit().putString("host",host).putBoolean("terms",terms).apply();
            mode.setText(use?"千问同传  ▾":"本机翻译  ▾");dlg.dismiss();
        });
    }
    void toggle() {
        if(engine!=null||waiting) {
            if(ending||!streaming||engine==null){stopAll("翻译已停止");return;}
            ending=true;accepting=heldForSpeech=false;
            releaseCapture();
            state.setText("正在接收最后一句…");go.setText("立即停止");
            engine.finish();return;
        }
        if(!video.loaded())return;
        if(video.youtube()&&(!video.ytReady||!video.lastError.isEmpty())){toast("请等待 YouTube 播放器就绪，或换一个允许嵌入的视频。");return;}
        if(cloud||video.youtube()){
            String p=(video.youtube()?"系统会请求录音和屏幕共享权限。应用只读取本应用获准播放的声音，不读取麦克风或录制画面。\n\n":"")+
                (cloud?"播放中的声音会发往百炼 "+host+" 进行实时翻译，可能产生费用。":"在手机上识别和翻译，首次使用需下载语言包。");
            new AlertDialog.Builder(this).setTitle("开始双语字幕").setMessage(p)
                .setNegativeButton("取消",null).setPositiveButton("继续",(d,i)->requestStart()).show();
        }else requestStart();
    }
    void requestStart(){
        if(!video.loaded()||waiting||engine!=null)return;
        video.pause();waiting=true;go.setText("取消准备");state.setText("正在准备双语字幕…");
        if(!video.youtube()){createEngine();return;}
        if(checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO},AUDIO);
        else requestScreen();
    }
    private void requestScreen(){
        if(!waiting||!video.youtube())return;
        try{startActivityForResult(getSystemService(MediaProjectionManager.class).createScreenCaptureIntent(),PROJECTION);}
        catch(Exception e){stopAll("无法申请系统播放音频授权，请选择本地文件。");}
    }
    @Override public void onRequestPermissionsResult(int req,String[] p,int[] granted){
        super.onRequestPermissionsResult(req,p,granted);
        if(req==AUDIO&&waiting){
            if(granted.length>0&&granted[0]==PackageManager.PERMISSION_GRANTED)requestScreen();
            else stopAll("未获系统录音权限，可继续观看或选择本地文件。");
        }
    }
    @Override protected void onActivityResult(int req,int result,Intent data){
        super.onActivityResult(req,result,data);
        if(req==PROJECTION&&waiting&&video.youtube()){
            if(result!=RESULT_OK||data==null){stopAll("未授权采集声音，可继续观看视频。");return;}
            Playback.current.set(this);
            try {startForegroundService(new Intent(this,Playback.class).putExtra("ticket",data));}
            catch(Exception e){stopAll("系统未允许启动音频采集，请在前台重试。");}
        }else if(req==PICK&&result==RESULT_OK&&data!=null&&data.getData()!=null){
            openLocal(data.getData());
        }else if(req==EXPORT) {
            if(result==RESULT_OK&&data!=null&&data.getData()!=null){
                String out=pendingExport;
                Uri uri=data.getData();
                new Thread(()->{
                    try(OutputStream o=getContentResolver().openOutputStream(uri,"wt")){
                        if(o==null)throw new IOException();
                        o.write(out.getBytes(StandardCharsets.UTF_8));o.flush();
                        h.post(()->toast("已保存双语字幕"));
                    }catch(Exception e){h.post(()->toast("保存失败，请更换目录重试"));}
                },"srt").start();
            }
            pendingExport="";
        }
    }
    @Override public void connected(){if(waiting&&video.youtube())createEngine();else releaseCapture();}
    @Override public void broken(String message){stopAll(message);}
    @Override public void data(byte[] b){if(accepting)feed(b);}
    @Override public void pcm(byte[] b){if(accepting)feed(b);}
    void feed(byte[] b){
        Engine e=engine;
        if(e==null||!accepting)return;
        for(int i=0;i+1<b.length;i+=4) {
            if(Math.abs((short)((b[i]&255)|(b[i+1]<<8)))>45){lastSignal=SystemClock.elapsedRealtime();break;}
        }
        e.put(b,now);
    }
    void createEngine(){
        int id=++epoch;
        final String prefix=(++segment)+"/";
        Engine.Ui ui=new Engine.Ui(){
            @Override public void ready(){
                if(id!=epoch)return;
                if(!foreground){stopAll("返回前台后可重新开始");return;}
                waiting=false;streaming=true;ending=false;
                sincePlay=lastSignal=SystemClock.elapsedRealtime();
                go.setText("停止翻译");state.setText((cloud?"千问实时同传":"本机翻译")+"  ·  正在等待视频声音");
                zh.setText("正在听取英文…");en.setText("播放视频后会显示双语字幕");
                if(video.exo!=null){
                    // A paused player may already have decoded and discarded its first
                    // PCM buffers before the speech engine was ready. Rebuild the
                    // decoder queue even when the seek target is exactly zero.
                    androidx.media3.exoplayer.ExoPlayer player=video.exo;
                    long start=player.getPlaybackState()==androidx.media3.common.Player.STATE_ENDED?0:player.getCurrentPosition();
                    suppressSeek=true;
                    try {
                        player.stop();
                        player.seekTo(start);
                        now=video.position=start;
                        accepting=true;
                        player.prepare();
                    } finally {suppressSeek=false;}
                } else {
                    now=video.position;
                    accepting=false;
                }
                video.play();
            }
            @Override public void note(String s){if(id==epoch)state.setText(s);}
            @Override public void line(String key,long start,long end,String src,String dst,boolean done){
                if(id!=epoch||(src.isEmpty()&&dst.isEmpty()))return;
                String k=prefix+key;
                boolean fresh=!rows.containsKey(k);
                Row r=rows.computeIfAbsent(k,v->new Row());
                r.start=start;r.end=end;r.en=src;r.zh=dst;r.done=done;
                if(fresh||lastKey.isEmpty()){
                    Row old=rows.get(lastKey);
                    if(old!=null&&!old.zh.isEmpty()&&old.end<=start+1400&&start-old.end<12000){
                        previous.setText(old.zh);previous.setVisibility(View.VISIBLE);
                    }else previous.setVisibility(View.GONE);
                    lastKey=k;
                }
                if(lastKey.equals(k)){
                    en.setText(src.isEmpty()?"正在识别英文…":src);
                    zh.setText(dst.isEmpty()?"正在翻译…":dst);
                }
                history.setText("字幕记录  "+rows.size());
                state.setText((cloud?"千问同传":"本机翻译")+"  ·  "+(done?"本句完成":"正在生成字幕"));
            }
            @Override public void ended(String s){if(id==epoch)stopAll(s);}
        };
        engine=cloud?new Cloud(ui,host,token,terms):new Local(this,ui);
        engine.start();
    }
    boolean suppressSeek;
    @Override public void seeked(){
        if(!streaming||ending||suppressSeek)return;
        accepting=streaming=heldForSpeech=false;
        if(video.exo!=null)video.pause();
        Engine e=engine;epoch++;engine=null;
        if(e!=null)e.close();
        waiting=true;state.setText("已跳转，正在同步新位置…");
        int tag=epoch;
        h.postDelayed(()->{if(tag==epoch&&waiting&&foreground)createEngine();},320);
    }
    @Override public void played(){if(streaming&&!ending){accepting=true;sincePlay=SystemClock.elapsedRealtime();state.setText("正在听取视频声音…");}}
    @Override public void finished(){if(streaming&&!ending)toggle();}
    @Override public void error(String message){stopAll(message);}
    void releaseCapture(){
        if(Playback.current.compareAndSet(this,null))stopService(new Intent(this,Playback.class));
    }
    void stopAll(String msg) {
        epoch++;accepting=waiting=ending=streaming=heldForSpeech=false;
        Engine old=engine;engine=null;
        if(old!=null)old.close();
        releaseCapture();
        if(go!=null)go.setText("开始翻译");
        if(state!=null&&!msg.isEmpty())state.setText(msg);
        if(zh!=null&&rows.isEmpty()){zh.setText("等待开始翻译");en.setText("英文原文会显示在这里");}
    }

    ArrayList<Row> snapshot(){
        ArrayList<Row> list=new ArrayList<>();
        for(Row r:rows.values())if(!r.zh.trim().isEmpty()||!r.en.trim().isEmpty())list.add(r);
        list.sort(Comparator.comparingLong(a->a.start));return list;
    }
    void showHistory(){
        ArrayList<Row> a=snapshot();
        if(a.isEmpty()){toast("收到第一句字幕后，就能在这里回看");return;}
        ArrayAdapter<Row> adapter=new ArrayAdapter<Row>(this,android.R.layout.simple_list_item_1,a){
            @Override public View getView(int i,View old,ViewGroup parent){
                Row r=getItem(i);LinearLayout card=box(false);pad(card,16,12);
                card.addView(text(Clip.time(r.start),12,TEAL,true));space(card,4);
                card.addView(text(r.zh.isEmpty()?"待翻译":r.zh,17,INK,true));space(card,4);
                card.addView(text(r.en,14,DIM,false));return card;
            }
        };
        AlertDialog d=new AlertDialog.Builder(this).setTitle("点击字幕回看")
            .setAdapter(adapter,(dlg,i)->{video.jump(a.get(i).start);video.play();}).setNegativeButton("关闭",null).create();
        d.show();d.getListView().setSelection(Math.max(0,a.size()-3));
    }
    void saveSrt() {
        ArrayList<Row> a=snapshot();a.removeIf(r->!r.done||r.zh.isEmpty());
        if(a.isEmpty()){toast("还没有完整译文，请等第一句翻译完成");return;}
        StringBuilder s=new StringBuilder();int n=1;
        for(int j=0;j<a.size();j++){
            Row r=a.get(j);long end=Math.max(r.start+1100,r.end+300);
            if(j+1<a.size()){
                long next=a.get(j+1).start;
                if(next==r.start)continue;
                end=Math.min(end,next);
            }
            s.append(Clip.cue(n++,r.start,end,r.en,r.zh));
        }
        pendingExport=s.toString();
        try{startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("application/x-subrip").putExtra(Intent.EXTRA_TITLE,"LingWave-"+System.currentTimeMillis()+".srt"),EXPORT);}
        catch(ActivityNotFoundException e){toast("未找到文件保存器");}
    }
    @Override protected void onResume(){
        super.onResume();foreground=true;
        if(video.web!=null)video.web.onResume();
        h.removeCallbacks(ticker);h.post(ticker);
    }
    @Override protected void onPause(){
        foreground=false;accepting=false;h.removeCallbacks(ticker);
        video.pause();
        super.onPause();
    }
    @Override protected void onStop(){
        if(engine!=null||Playback.current.get()==this)stopAll("切到后台后翻译已停止，点击开始可继续。");
        if(video.web!=null)video.web.onPause();
        super.onStop();
    }
    @Override protected void onDestroy(){
        stopAll("");token="";h.removeCallbacksAndMessages(null);video.release();super.onDestroy();
    }
}
