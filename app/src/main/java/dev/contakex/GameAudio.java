package dev.contakex;

import java.io.*;

/** Independent 10 ms stereo IMA ADPCM blocks. Dropping one never changes the next predictor. */
final class GameAudio {
    static final int BYTES=6+LiveAudio.FRAMES-1;
    private static final int[] ADJUST={-1,-1,-1,-1,2,4,6,8};
    private static final int[] STEP={
        7,8,9,10,11,12,13,14,16,17,19,21,23,25,28,31,34,37,41,45,50,55,60,66,
        73,80,88,97,107,118,130,143,157,173,190,209,230,253,279,307,337,371,408,
        449,494,544,598,658,724,796,876,963,1060,1166,1282,1411,1552,1707,1878,
        2066,2272,2499,2749,3024,3327,3660,4026,4428,4871,5358,5894,6484,7132,
        7845,8630,9493,10442,11487,12635,13899,15289,16818,18500,20350,22385,
        24623,27086,29794,32767};
    private int predictor,index;
    private static int sample(byte[] pcm,int pos) {
        return (pcm[pos]&255)|(pcm[pos+1]<<8);
    }
    private static void put(byte[] pcm,int pos,int sample) {
        pcm[pos]=(byte)sample; pcm[pos+1]=(byte)(sample>>8);
    }
    private int advance(int code) {
        int step=STEP[index];
        int delta=step>>3;
        if((code&4)!=0) delta+=step;
        if((code&2)!=0) delta+=step>>1;
        if((code&1)!=0) delta+=step>>2;
        predictor=Math.max(-32768,Math.min(32767,predictor+((code&8)==0?delta:-delta)));
        index=Math.max(0,Math.min(88,index+ADJUST[code&7]));
        return predictor;
    }
    private int encode(int value) {
        int step=STEP[index],diff=value-predictor,code=diff<0?8:0;
        diff=Math.abs(diff);
        if(diff>=step) { code|=4; diff-=step; }
        if(diff>=step/2) { code|=2; diff-=step/2; }
        if(diff>=step/4) code|=1;
        advance(code); return code;
    }
    void pack(byte[] pcm,byte[] out) {
        for(int ch=0;ch<2;ch++) {
            int offset=ch*2;
            predictor=sample(pcm,offset);
            put(out,offset,predictor);
            int sum=0;
            for(int j=offset;j<offset+32;j+=4) sum+=Math.abs(sample(pcm,j+4)-sample(pcm,j));
            index=0;
            while(index<88 && STEP[index]<sum/8) index++;
            out[4+ch]=(byte)index;
            for(int i=1;i<LiveAudio.FRAMES;i++) {
                int v=encode(sample(pcm,i*4+offset));
                if(ch==0) out[i+5]=(byte)v;
                else out[i+5]|=(byte)(v<<4);
            }
        }
    }
    void unpack(byte[] input,byte[] pcm) throws IOException {
        for(int ch=0;ch<2;ch++) {
            int offset=ch*2;
            predictor=sample(input,offset);
            put(pcm,offset,predictor);
            index=input[4+ch]&255;
            if(index>=STEP.length) throw new IOException("invalid sound index");
            for(int i=1;i<LiveAudio.FRAMES;i++)
                put(pcm,i*4+offset,advance((input[i+5]>>(ch*4))&15));
        }
    }
}
