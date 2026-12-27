package app.lingwave.viewer;

import java.nio.*;
import java.util.function.Consumer;

// PCM16, interleaved. Downmix and average each source interval, preserving fractional phase.
final class Pcm {
    final Consumer<byte[]> out;
    int rate=16000,channels=1,phase,sum,n,p;
    byte[] frame=new byte[3200]; // 100 ms
    Pcm(Consumer<byte[]> sink){out=sink;}
    synchronized void reset(int hz,int ch) {
        phase=sum=n=p=0;
        rate=hz; channels=ch;
    }
    synchronized void feed(ByteBuffer src) {
        if(channels<=0 || rate<=0) return;
        ByteBuffer b=src.duplicate().order(ByteOrder.LITTLE_ENDIAN);
        while(b.remaining()>=2*channels) {
            int v=0;
            for(int k=0;k<channels;k++) v+=b.getShort();
            sum+=v/channels;n++;
            phase+=16000;
            if(phase<rate) continue;
            int x=sum/n;
            sum=n=0;
            while(phase>=rate) {
                phase-=rate;
                frame[p++]=(byte)x;
                frame[p++]=(byte)(x>>8);
                if(p==frame.length) {
                    byte[] complete=frame; frame=new byte[3200];p=0;out.accept(complete);
                }
            }
        }
    }
}
