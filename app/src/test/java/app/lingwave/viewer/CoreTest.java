package app.lingwave.viewer;

import java.nio.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class CoreTest {
    @Test public void youtube() {
        String id="A1_b-CDEF98";
        for(String s:new String[]{"https://www.youtube.com/watch?list=pl&v="+id,
          "https://m.youtube.com/shorts/"+id+"?si=123", "youtube.com/live/"+id,
          "分享 https://youtu.be/"+id+"?t=1m7s", "https://www.youtube-nocookie.com/embed/"+id})
            assertEquals(id, Clip.parse(s).id);
        assertEquals(67,Clip.parse("https://youtu.be/"+id+"?t=1m7s").start);
        assertNull(Clip.parse("https://www.youtube.com.evil.org/watch?v="+id));
        assertNull(Clip.parse("https://youtu.be/short"));
        assertNull(Clip.parse("https://youtube.com/playlist?list="+id));
    }
    @Test public void times() {
        assertEquals("01:02:03,004",Clip.stamp(3723004));
        assertEquals("1\n00:00:00,000 --> 00:00:02,250\n交换机\nswitch\n\n",Clip.cue(1,0,2250,"switch","交换机"));
    }
    @Test public void pcm() {
        for(int rate:new int[]{8000,16000,44100,48000}) {
            int[] count={0};
            Pcm p=new Pcm(bytes->{
                assertEquals(3200,bytes.length);
                assertEquals(500,ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getShort());
                count[0]++;
            });
            p.reset(rate,2);
            ByteBuffer b=ByteBuffer.allocate(4*rate).order(ByteOrder.LITTLE_ENDIAN);
            for(int i=0;i<rate;i++) b.putShort((short)1200).putShort((short)-200);
            b.flip(); p.feed(b);
            assertEquals(10,count[0]);assertEquals(0,b.position());
        }
    }

    @Test public void timedAndInvalidUrls() {
        String id="m7nAWrE3bKo";
        assertEquals(3723,Clip.parse("https://youtu.be/"+id+"?t=1h2m3s").start);
        assertEquals(124,Clip.parse("https://www.youtube.com/watch?v="+id+"&start=124").start);
        assertEquals(0,Clip.parse("https://www.youtube.com/watch?v="+id+"&t=invalid").start);
        assertEquals(604800,Clip.parse("https://youtu.be/"+id+"?t=999999h").start);
        assertNull(Clip.parse(null));
        assertNull(Clip.parse("https://example.org/watch?v="+id));
        assertNull(Clip.parse("https://youtu.be/abcdefghij@@"));
        assertNull(Clip.parse("https://youtube.com/watch?v=abcdefghijkX"));
        assertNull(Clip.parse("x".repeat(8200)+" https://youtu.be/"+id));
    }
    @Test public void subtitleBoundaries() {
        assertEquals("00:00:00,000",Clip.stamp(-20));
        assertEquals("00:01:00,000",Clip.stamp(60000));
        assertEquals("12:59:59,999",Clip.stamp(46799999));
        assertEquals("7\n00:00:00,002 --> 00:00:00,003\n网关\n\n",Clip.cue(7,2,1,""," 网关 "));
    }
    @Test public void packedShortAudio() {
        int[] count={0};
        Pcm pcm=new Pcm(frame->{
            assertEquals(3200,frame.length);
            ByteBuffer b=ByteBuffer.wrap(frame).order(ByteOrder.LITTLE_ENDIAN);
            while(b.remaining()>=2)assertEquals(-1200,b.getShort());
            count[0]++;
        });
        pcm.reset(44100,1);
        for(int i=0;i<100;i++) {
            ByteBuffer b=ByteBuffer.allocateDirect(882).order(ByteOrder.LITTLE_ENDIAN);
            for(int j=0;j<441;j++)b.putShort((short)-1200);
            b.flip();
            pcm.feed(b.asReadOnlyBuffer());
        }
        assertEquals(10,count[0]);
    }
    @Test public void resetDiscardsAudioFromPriorSeek() {
        int[] count={0};
        Pcm pcm=new Pcm(frame->{
            assertEquals(1200,ByteBuffer.wrap(frame).order(ByteOrder.LITTLE_ENDIAN).getShort());
            count[0]++;
        });
        pcm.reset(16000,1);
        pcm.feed(ByteBuffer.allocate(3198));
        pcm.reset(16000,1);
        ByteBuffer b=ByteBuffer.allocate(3200).order(ByteOrder.LITTLE_ENDIAN);
        while(b.hasRemaining())b.putShort((short)1200);
        b.flip();
        pcm.feed(b);
        assertEquals(1,count[0]);
    }

    @Test public void pauseAndResumeWithHysteresis() {
        assertFalse(AudioPace.hold(24,false));
        assertTrue(AudioPace.hold(25,false));
        assertTrue(AudioPace.hold(6,true));
        assertFalse(AudioPace.hold(5,true));
        assertFalse(AudioPace.hold(6,false));
    }
    @Test public void burstFollowedByRecovery() {
        int toggles=0;
        boolean held=false;
        for(int n:new int[]{1,6,24,44,31,24,15,9,6,5,7,13,24,23,2,0}) {
            boolean next=AudioPace.hold(n,held);
            if(next!=held)toggles++;
            held=next;
        }
        assertEquals(2,toggles);
        assertFalse(held);
    }

    private byte[] voiced(){
        ByteBuffer b=ByteBuffer.allocate(3200).order(ByteOrder.LITTLE_ENDIAN);
        while(b.hasRemaining())b.putShort((short)1100);
        return b.array();
    }
    @Test public void pausesSplitAtGapsOnly(){
        SpeechPause p=new SpeechPause();
        byte[] voice=voiced(),silence=new byte[3200];
        for(int n=0;n<15;n++)assertFalse(p.boundary(voice));
        assertFalse(p.boundary(silence));
        assertFalse(p.boundary(voice));
        assertFalse(p.boundary(silence));
        assertTrue(p.boundary(silence));
        p.reset();
        for(int n=0;n<40;n++)assertFalse(p.boundary(silence));
    }
    @Test public void fallbackForSpeechWithoutGaps(){
        SpeechPause p=new SpeechPause();
        byte[] voice=voiced();
        for(int n=0;n<84;n++)assertFalse(p.boundary(voice));
        assertTrue(p.boundary(voice));
    }
}
