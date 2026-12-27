package com.quietpixel.readiumlab;
public class ReadingContextFenceChecks{
 static int n;static void c(boolean v){if(!v)throw new AssertionError("check "+(n+1));n++;}
 public static void main(String[]args){
  String a="a".repeat(64),b="b".repeat(64);
  var fence=new ReadingContextFence();var ticket=fence.capture(a,5);
  c(fence.current(ticket,a,5));c(!fence.current(ticket,b,5));c(!fence.current(ticket,a,6));
  fence.moved();c(!fence.current(ticket,a,5));
  var next=fence.capture(a,5);c(fence.current(next,a,5));
  // Same book rewind, even if the reader returns to an identical page/location later.
  fence.moved();fence.moved();c(!fence.current(next,a,5));
  var rewound=fence.capture(a,5);c(fence.current(rewound,a,5));c(!fence.current(null,a,5));
  try{fence.capture("wrong",5);throw new AssertionError();}catch(IllegalArgumentException expected){n++;}
  System.out.println("ReadingContextFence: "+n+" checks; same-book rewind invalidates stale work");
 }
}
