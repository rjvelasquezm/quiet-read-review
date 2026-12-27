package com.quietpixel.readiumlab;
public final class EditionRouteTest {
 private static int n;
 private static void check(boolean ok,String reason){n++;if(!ok)throw new AssertionError(reason);}
 public static void main(String[]args){
  String a="a".repeat(64),b="b".repeat(64);
  var route=new EditionRoute();
  check(!route.owns(null),"nothing on cold launch");
  var first=route.begin(a);check(route.owns(first),"edition A entitled");
  var next=route.begin(b);check(route.owns(next),"edition B entitled");
  check(!route.owns(first),"late A callback cannot write after switch");
  route.invalidate();check(!route.owns(next),"stop invalidates B");
  var later=route.begin(b);check(route.owns(later),"explicit B re-open");
  check(!route.owns(next),"old generation cannot write even same book");
  try{route.begin("not an edition");throw new AssertionError();}catch(IllegalArgumentException expected){n++;}
  check(route.owns(later),"invalid input doesn't change current");
  route.invalidate();check(!route.owns(later),"close invalidates current");
  System.out.println(n+" edition-routing assertions passed (actual service guard, host only).");
 }
}
