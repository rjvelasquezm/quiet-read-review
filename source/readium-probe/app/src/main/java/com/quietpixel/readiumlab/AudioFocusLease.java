package com.quietpixel.readiumlab;

/** Token-based permission to make sound. Old callbacks cannot grant or revoke a new lease.
 * Default and process restart are silent. Every loss invalidates the lease, even transient.
 */
final class AudioFocusLease {
    private long generation;
    private boolean granted;
    private boolean pending;
    synchronized long begin(){granted=false;pending=true;return ++generation;}
    synchronized boolean grant(long token){
        if(token!=generation||!pending)return false;
        pending=false;granted=true;return true;
    }
    synchronized boolean lose(long token){
        if(token!=generation||(!pending&&!granted))return false;
        pending=false;granted=false;++generation;return true;
    }
    synchronized void release(){pending=false;granted=false;++generation;}
    synchronized boolean allowed(){return granted;}
}
