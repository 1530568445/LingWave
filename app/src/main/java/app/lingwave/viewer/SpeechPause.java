package app.lingwave.viewer;

/** Detect a short gap near a spoken phrase boundary in 16 kHz PCM16 mono. */
final class SpeechPause {
    private int quiet,elapsed;
    private boolean speech;
    boolean boundary(byte[] pcm){
        // Each full window covers 20 ms. Count only consecutive quiet windows.
        for(int base=0;base+640<=pcm.length;base+=640){
            long energy=0;
            for(int k=base;k<base+640;k+=2){
                int x=(short)((pcm[k]&255)|(pcm[k+1]<<8));
                energy+=(long)x*x;
            }
            if(energy<320L*110*110)quiet++;
            else{quiet=0;speech=true;}
            elapsed++;
        }
        return (speech && elapsed>=50 && quiet>=7) ||
               (speech && elapsed>=220 && quiet>=4) || elapsed>=425;
    }
    void reset(){speech=false;quiet=elapsed=0;}
}
