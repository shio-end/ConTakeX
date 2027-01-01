package dev.contakex;

/** Per-projection load shedding. Only the capture thread changes the encoder.
 * Limits are relative to the approved choice and never raise any of its targets. */
final class StreamRecovery {
    static final int ORIGINAL=0, BALANCED=1, LIGHT=2, MINIMUM=3;
    static final int AUTOMATIC=1, RESCUE=2, RESTORE=3;
    static final int NONE=0, KEYFRAME=1, REOPEN=2;
    private static final int[] EDGES={0,720,540,480};
    private static final int[] FRAMES={0,60,30,24};
    private static final int[] RATES={0,4800,2800,1600};
    private final StreamSpec original;
    private int level,wanted,poor;
    private long lastChange,lastCommand=-10000,lastFrame,lastTouch=-10000;
    private long firstLag=-1;
    private boolean pending,keyRequested,gotPicture,resetForSilence;
    private int actualFps;

    StreamRecovery(StreamSpec choice,int thermal,long now) {
        original=choice;
        level=wanted=thermalFloor(thermal);
        opened(now,choice.fps);
    }
    private static int thermalFloor(int status) {
        // Android PowerManager: MODERATE, SEVERE and CRITICAL.
        return status>=4?MINIMUM:status>=3?LIGHT:status>=2?BALANCED:ORIGINAL;
    }
    static StreamSpec limit(StreamSpec choice,int level) {
        if(level==ORIGINAL) return choice;
        int width=choice.edge==0?EDGES[level]:Math.min(choice.edge,EDGES[level]);
        return new StreamSpec(StreamSpec.CUSTOM,width,Math.min(choice.fps,FRAMES[level]),
                Math.min(choice.kbps,RATES[level]));
    }
    synchronized int level() { return level; }
    synchronized StreamSpec choice() { return limit(original,level); }
    synchronized void opened(long now,int fps) {
        actualFps=fps;
        lastChange=lastFrame=now;
        poor=0; firstLag=-1;
        keyRequested=false; gotPicture=false;
    }
    synchronized void input(long now) {
        // A first tap on an idle screen must have time to produce a frame.
        if(now-lastTouch>=2000 && gotPicture) { lastFrame=now; keyRequested=false; }
        lastTouch=now;
    }
    private int next() {
        StreamSpec current=choice();
        for(int i=level+1;i<=MINIMUM;i++) {
            StreamSpec candidate=limit(original,i);
            if(candidate.edge!=current.edge || candidate.fps!=current.fps || candidate.kbps!=current.kbps)
                return i;
        }
        return level;
    }
    private void reduce() {
        int target=next();
        if(target!=level && !pending) { wanted=target; pending=true; }
    }
    synchronized void feedback(int action,int thermal,long now) {
        if(now-lastCommand<1500 || pending) return;
        if(action==AUTOMATIC && next()==level && now-lastCommand<10000) return;
        lastCommand=now;
        int floor=thermalFloor(thermal);
        if(action==RESTORE) wanted=floor;
        else if(action==RESCUE) wanted=Math.max(floor,Math.max(LIGHT,level));
        else if(action==AUTOMATIC) wanted=Math.max(floor,next());
        else return;
        pending=true;
    }
    synchronized void sample(CastStats.Snapshot s,int thermal,long now) {
        int floor=thermalFloor(thermal);
        if(floor>level) { wanted=Math.max(floor,wanted); pending=true; return; }
        if(now-lastChange<1300 || pending) return;
        // Low capture FPS by itself is normal on a still home screen.
        boolean interactive=now-lastTouch<1200;
        boolean slow=(interactive || s.encoded>=12) && s.encoded<Math.min(45,actualFps*3/4);
        boolean overloaded=s.dropped>=4 || s.writeMs>=110 || slow;
        poor=overloaded?poor+1:0;
        if(poor>=2) reduce();
    }
    synchronized void picture(long now,long ageUs) {
        lastFrame=now; keyRequested=false; gotPicture=true; resetForSilence=false;
        // Ignore rebased vendor timestamps rather than comparing different clocks.
        if(ageUs>=85000 && ageUs<=500000 && now-lastChange>=1200) {
            if(firstLag<0) firstLag=now;
            if(now-firstLag>=700) reduce();
        } else firstLag=-1;
    }
    synchronized int poll(long now) {
        if(!pending && now-lastFrame>=1400 && !resetForSilence &&
                (!gotPicture || now-lastTouch<2000)) {
            resetForSilence=true;
            wanted=next(); pending=true;
        }
        if(pending) { pending=false; level=wanted; return REOPEN; }
        if(!keyRequested && now-lastFrame>=500 && (!gotPicture || now-lastTouch<2000)) {
            keyRequested=true;
            return KEYFRAME;
        }
        return NONE;
    }

    /** Distinguish real decoder starvation from a still screen and a single slow sample. */
    static final class Viewer {
        private int slowWindows;
        void reset() { slowWindows=0; }
        boolean slow(int received,int shown) {
            if(received>=12 && shown*3<received*2) slowWindows++;
            else reset();
            if(slowWindows<2) return false;
            reset();
            return true;
        }
    }
}
