package com.quietpixel.readiumlab;

/** Binds each asynchronous service session to one immutable edition and one generation.
 * Cancellation invalidates the old capability before closing the old player.
 */
final class EditionRoute {
    record Ticket(String edition,long generation) {}
    private long generation;
    private String current;
    synchronized Ticket begin(String edition){
        if(edition==null||!edition.matches("[a-f0-9]{64}"))throw new IllegalArgumentException("Invalid edition identity");
        current=edition;return new Ticket(edition,++generation);
    }
    synchronized void invalidate(){current=null;++generation;}
    synchronized boolean owns(Ticket ticket){
        return ticket!=null&&current!=null&&current.equals(ticket.edition())&&generation==ticket.generation();
    }
}
