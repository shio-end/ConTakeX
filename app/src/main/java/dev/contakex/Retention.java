package dev.contakex;

/** Local policy. Zero is an explicit opt-out, never the default. */
final class Retention {
    static final int[] OPTIONS={10,15,20,30,0};
    static int safe(int m) {
        for (int n:OPTIONS) if (n==m) return n;
        return 10;
    }
    static long ttl(int minutes) {
        int m=safe(minutes);
        return m==0 ? Long.MAX_VALUE : m*60000L;
    }
    static long remaining(int minutes,long lastWall,long lastElapsed,int boot,
                          long wall,long elapsed,int nowBoot) {
        if (safe(minutes)==0) return Long.MAX_VALUE;
        if (lastWall<=0 || lastElapsed<0 || wall<lastWall) return 0;
        long age=wall-lastWall;
        if (boot==nowBoot) {
            if (elapsed<lastElapsed) return 0;
            age=Math.max(age,elapsed-lastElapsed);
        }
        return Math.max(0,ttl(minutes)-age);
    }
    static int waitTimeout(int m) {
        return m==0 ? 0 : (int)ttl(m)+5000;
    }
}
