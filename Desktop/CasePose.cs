using System;

// Preview-local hysteresis. A fully charged or bouncing contact is not an undock.
// Bits 0 and 1 refer to the left and right bud respectively.
sealed class CasePose {
    // Only a fresh audio connection with evidence of a bud in the case qualifies.
    // In particular charge=1, wear=3 has been seen while both buds were worn.
    public static bool openCandidate(int charge, int wear) {
        return charge == 3 || ((charge == 1 || charge == 2) && wear == 0);
    }

    public int docked, known;
    public bool bothWorn;
    private int previousWorn,stable;
    private long lastSample=-1;
    private int initialSingle=-1;
    private long initialTime;
    private int conflicts;
    private long lastConflict;

    // On an actual new case connection one bud can already be full. A single
    // charging bit with no wear does not prove the other bud is outside.
    public void beginOpening(int charge, int wear, long now) {
        if (!openCandidate(charge, wear)) return;
        docked = known = 3;
        lastSample = initialTime = now;
        initialSingle = charge == 3 ? 0 : charge;
    }

    public void observe(int charge,int wear,long now) {
        // A constant single charge bit was observed on opening the panel while
        // both buds were worn. Never override an actual docking transition.
        if(charge>=0 && initialSingle<0) {
            initialSingle=(charge==1 || charge==2) ? charge : 0;
            initialTime=now;
        }
        if(initialSingle>0 && charge>=0) {
            if(charge!=initialSingle || (wear>0 && wear!=3)) {
                initialSingle=0;
                conflicts=0;
            } else if(wear==3) {
                if(now-lastConflict>4000 && conflicts<3) conflicts=0;
                lastConflict=now;
                conflicts=Math.Min(3,conflicts+1);
                if(conflicts>=3) {
                    docked=0;
                    known=previousWorn=stable=3;
                    bothWorn=true;
                    lastSample=now;
                    return;
                }
                if(known==0 && now-initialTime<4000) return;
            } else if(wear==0) {
                conflicts=0;
                if(known==0) docked=3;
            } else if((known==0 && now-initialTime<4000)
                    || (conflicts>=3 && now-lastConflict<=4000)) return;
        }
        // A short timeout must not undo a confirmed two-ear pose on replay.
        if(bothWorn && now-lastSample<=15000 && (charge<0 || (charge==0 && wear<0))) return;
        if(charge<0 || lastSample<0 || now-lastSample>12000) {
            previousWorn=stable=0;
            bothWorn=false;
        }
        if(charge<0) return;
        lastSample=now;
        int worn=wear<0 ? 0 : (wear & ~charge & 3);
        int removed=worn & previousWorn;
        previousWorn=worn;
        docked=(docked|charge)&~removed;
        known=3;
        stable=worn==3 ? Math.Min(3,stable+1) : 0;
        bothWorn=stable>=3 && docked==0;
    }

    public bool canDismiss(long now) {
        return docked==3 && lastSample>=0 && now-lastSample<8000;
    }
}
