package com.quietpixel.readiumlab;
public final class AudioFocusLeaseTest{
    private static int n;
    private static void check(boolean ok,String msg){n++;if(!ok)throw new AssertionError(msg);}
    public static void main(String[]args){
        var gate=new AudioFocusLease();
        check(!gate.allowed(),"silent initially");
        check(!gate.grant(0),"unsolicited result must not enable audio");
        long a=gate.begin();check(!gate.allowed(),"no output when requesting");
        check(gate.grant(a)&&gate.allowed(),"platform grant");
        check(!gate.grant(a),"duplicate grant ignored");
        check(gate.lose(a)&&!gate.allowed(),"transient loss revokes");
        check(!gate.grant(a)&&!gate.allowed(),"late gain must not resume");
        long b=gate.begin();check(!gate.allowed(),"fresh explicit request");
        check(gate.grant(b)&&gate.allowed(),"new grant");
        check(!gate.lose(a)&&gate.allowed(),"stale loss ignored");
        gate.release();check(!gate.allowed(),"pause releases");
        check(!gate.grant(b),"old grant cannot restart");
        long c=gate.begin();gate.release();check(!gate.grant(c)&&!gate.allowed(),"cancel before focus result");
        var fresh=new AudioFocusLease();check(!fresh.allowed(),"process recreation is silent");
        System.out.println(n+" focus lease assertions passed (host, not Android platform focus).");
    }
}
