package app.lingwave.viewer;

import android.util.Base64;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.json.*;
import okhttp3.*;

final class Cloud extends Engine {
    private static final OkHttpClient CLIENT=new OkHttpClient.Builder()
        .connectTimeout(12,TimeUnit.SECONDS).readTimeout(0,TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).pingInterval(20,TimeUnit.SECONDS).build();
    private final String host,token;
    private final boolean glossary;
    private volatile WebSocket socket;
    private static final class Part {
        long start;
        String en="",zh="";
        boolean translated;
        Part(long t){start=Math.max(0,t-500);}
    }
    private final LinkedHashMap<String,Part> parts=new LinkedHashMap<>();
    private final LinkedHashMap<String,String> joins=new LinkedHashMap<>();
    Cloud(Ui ui,String host,String token,boolean glossary){
        super(ui);this.host=host;this.token=token;this.glossary=glossary;
    }
    static boolean validHost(String h){
        return h.matches("[a-z0-9][a-z0-9-]{0,61}[a-z0-9]\\.(cn-beijing|ap-southeast-1)\\.maas\\.aliyuncs\\.com");
    }
    @Override void start(){
        if(!validHost(host)||!token.matches("st-[a-zA-Z0-9._~-]{6,2048}")) {
            end("请在同传设置里填写百炼 API Host 和临时令牌。");return;
        }
        String path="/api-ws/v1/realtime?model=qwen3.8-livetranslate-flash-realtime";
        Request req=new Request.Builder().url("wss://"+host+path)
                .header("Authorization","Bearer "+token).build();
        announce("正在连接千问同传…");
        socket=CLIENT.newWebSocket(req,new WebSocketListener(){
            @Override public void onMessage(WebSocket ws,String text) {
                if(stopped)return;
                try{event(ws,new JSONObject(text));}
                catch(Exception e){end("云端返回格式异常，已停止发送音频。");}
            }
            @Override public void onFailure(WebSocket ws,Throwable t,Response resp) {
                if(stopped)return;
                int code=resp==null?0:resp.code();
                if(code==401||code==403) end("令牌失效或没有模型权限，请重新获取临时令牌。");
                else if(code==429)end("请求过多或额度不足，请稍后重试。");
                else end("同传连接失败"+(code==0?"":" ("+code+")")+"，请检查网络和 API Host。");
            }
            @Override public void onClosing(WebSocket ws,int code,String why){
                ws.close(1000,null);
                if(!stopped)end(finishing?"本次翻译已完成":"云端断开连接，请重新开始。");
            }
        });
        main.postDelayed(()->{if(!stopped&&!ready&&!finishing)end("连接超时，请检查网络、地域和令牌。");},18000);
    }
    private String config()throws JSONException {
        JSONObject translate=new JSONObject().put("language","zh");
        if(glossary) {
            JSONObject terms=new JSONObject().put("subnet mask","子网掩码").put("router","路由器")
                 .put("switch","交换机").put("default gateway","默认网关").put("access point","无线接入点")
                 .put("routing table","路由表").put("load balancing","负载均衡").put("firewall","防火墙");
            translate.put("corpus",new JSONObject().put("phrases",terms));
        }
        JSONObject input=new JSONObject()
            .put("format",new JSONObject().put("type","pcm").put("sample_rate",16000))
            .put("turn_detection",new JSONObject().put("type","server_vad").put("silence_duration_ms",550));
        JSONObject session=new JSONObject()
            .put("input_modalities",new JSONArray().put("audio"))
            .put("output_modalities",new JSONArray().put("text"))
            .put("audio",new JSONObject().put("input",input)).put("translation",translate);
        return new JSONObject().put("type","session.update").put("session",session).toString();
    }
    private void event(WebSocket ws,JSONObject o)throws JSONException {
        String type=o.optString("type");
        if("session.created".equals(type)){ws.send(config());return;}
        if("session.updated".equals(type)){online();return;}
        if("session.finished".equals(type)){ws.close(1000,null);end("本次翻译已完成");return;}
        if("error".equals(type)||type.endsWith("transcription.failed")){
            JSONObject err=o.optJSONObject("error");
            String code=err==null?"":err.optString("code");
            end("同传服务报错 "+(code.matches("[a-zA-Z0-9._-]{1,55}")?code:"")+"，请核对模型权限与额度。");return;
        }
        if(type.equals("response.done")){
            JSONObject response=o.optJSONObject("response");
            if(response!=null&&"failed".equals(response.optString("status")))end("同传服务未能完成本句，重试可继续。");
            return;
        }
        if(type.equals("conversation.item.created")) {
            JSONObject item=o.optJSONObject("item");
            String prev=o.optString("previous_item_id","");
            if(item!=null&&item.optString("role").equals("assistant")&&!prev.isEmpty()&&!prev.equals("null")){
                joins.put(item.optString("id"),prev);
                if(joins.size()>160)joins.remove(joins.keySet().iterator().next());
            }
            return;
        }
        String key=o.optString("item_id","");
        if(key.isEmpty())return;
        boolean asr=type.startsWith("conversation.item.input_audio_transcription.");
        boolean target=type.equals("response.text.delta")||type.equals("response.text.done");
        boolean begin=type.equals("input_audio_buffer.speech_started");
        if(!asr&&!target&&!begin)return;
        if(target) key=joins.getOrDefault(key,key);
        Part x=parts.get(key);
        if(x==null){x=new Part(now);parts.put(key,x);}
        if(parts.size()>160)parts.remove(parts.keySet().iterator().next());
        if(begin)return;
        if(asr) {
            if(type.endsWith(".completed"))x.en=o.optString("transcript",x.en);
            else if(type.endsWith(".delta"))x.en+=o.optString("delta");
        } else {
            if(type.endsWith(".done")){x.zh=o.optString("text",x.zh);x.translated=true;}
            else x.zh+=o.optString("delta");
        }
        emit(key,x.start,now,x.en.trim(),x.zh.trim(),x.translated);
    }
    @Override void put(byte[] a,long ms) {
        now=ms;
        WebSocket w=socket;
        if(stopped||!ready||finishing||w==null)return;
        String b=Base64.encodeToString(a,Base64.NO_WRAP);
        if(w.queueSize()>150000||!w.send("{\"type\":\"input_audio_buffer.append\",\"audio\":\""+b+"\"}")){
            ready=false;end("网络延迟过高，翻译已停止。恢复网络后可继续。");
        }
    }
    @Override void finish() {
        if(finishing)return;
        finishing=true;
        if(socket!=null&&ready)socket.send("{\"type\":\"session.finish\"}");
        else end("翻译已停止");
        main.postDelayed(()->{if(!stopped)end("收尾超时，已保留收到的字幕。");},10000);
    }
    @Override void close(){stopped=true;if(socket!=null)socket.cancel();}
}
