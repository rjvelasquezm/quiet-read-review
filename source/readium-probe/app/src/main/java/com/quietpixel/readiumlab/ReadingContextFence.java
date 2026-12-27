package com.quietpixel.readiumlab;

/** Invalidates asynchronous reading context on every deliberate page/position/mode move,
 * including rewinding within one immutable edition. A book-only generation is insufficient. */
final class ReadingContextFence {
    record Ticket(long epoch,String edition,long editionGeneration) {}
    private long epoch;
    synchronized void moved(){epoch++;}
    synchronized Ticket capture(String edition,long editionGeneration){
        if(edition==null||!edition.matches("[a-f0-9]{64}"))throw new IllegalArgumentException("edition");
        return new Ticket(epoch,edition,editionGeneration);
    }
    synchronized boolean current(Ticket ticket,String edition,long editionGeneration){
        return ticket!=null&&ticket.epoch==epoch&&ticket.edition.equals(edition)&&ticket.editionGeneration==editionGeneration;
    }
}
