package com.quietpixel.planbridge;
import android.content.Intent;
import android.content.pm.*;
import android.os.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowBinder;
import org.robolectric.shadows.ShadowPackageManager;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=33)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
public class BridgeRuntimeTest {
    @Test public void unauthorizedCallerCannotReadOrRequest() throws Exception {
        ServiceController<PlanBridgeService> controller=Robolectric.buildService(PlanBridgeService.class).create();
        try{
            PlanBridgeService service=controller.get();
            IPlanBridge binder=IPlanBridge.Stub.asInterface(service.onBind(new Intent()));
            ShadowBinder.setCallingUid(22222);
            try{binder.status();fail("Unauthorized status permitted");}catch(SecurityException expected){}
            try{binder.explain("mock","fake excerpt","test",true);fail("Unauthorized request permitted");}catch(SecurityException expected){}
            try{binder.beginSignIn(false);fail("Unauthorized sign-in permitted");}catch(SecurityException expected){}
        }finally{controller.destroy();}
    }
    @Test public void sameSignerWrongLaneCannotReadOrRequest() throws Exception{
        ServiceController<PlanBridgeService> controller=Robolectric.buildService(PlanBridgeService.class).create();
        try{
            PlanBridgeService service=controller.get();
            PackageManager pm=service.getPackageManager();
            ShadowPackageManager shadow=shadowOf(pm);
            Signature trusted=new Signature(new byte[]{10,11,12});
            String own=service.getPackageName(),wrong="com.quietpixel.reader";
            PackageInfo ownInfo=shadow.getInternalMutablePackageInfo(own);ownInfo.signatures=new Signature[]{trusted};
            int ownUid=android.os.Process.myUid(),wrongUid=22224;
            PackageInfo rp=new PackageInfo();rp.packageName=wrong;rp.signatures=new Signature[]{trusted};
            rp.applicationInfo=new ApplicationInfo();rp.applicationInfo.packageName=wrong;rp.applicationInfo.uid=wrongUid;shadow.installPackage(rp);
            shadow.setPackagesForUid(ownUid,own);shadow.setPackagesForUid(wrongUid,wrong);
            ShadowBinder.setCallingUid(wrongUid);
            assertEquals(PackageManager.SIGNATURE_MATCH,pm.checkSignatures(wrongUid,ownUid));
            IPlanBridge binder=IPlanBridge.Stub.asInterface(service.onBind(new Intent()));
            try{binder.status();fail("Cross-lane status permitted");}catch(SecurityException expected){}
            try{binder.explain("mock","fake excerpt","test",true);fail("Cross-lane request permitted");}catch(SecurityException expected){}
        }finally{controller.destroy();}
    }
    @Test public void sameSignerReaderNoSessionAndNoConsentFailClosed() throws Exception{
        ServiceController<PlanBridgeService> controller=Robolectric.buildService(PlanBridgeService.class).create();
        try{
            PlanBridgeService service=controller.get();
            PackageManager pm=service.getPackageManager();
            ShadowPackageManager shadow=shadowOf(pm);
            Signature trusted=new Signature(new byte[]{10,11,12});
            String own=service.getPackageName(),reader="com.quietpixel.readiumlab";
            PackageInfo ownInfo=shadow.getInternalMutablePackageInfo(own);ownInfo.signatures=new Signature[]{trusted};
            int ownUid=android.os.Process.myUid(),readerUid=22223;
            PackageInfo rp=new PackageInfo();rp.packageName=reader;rp.signatures=new Signature[]{trusted};rp.applicationInfo=new ApplicationInfo();rp.applicationInfo.packageName=reader;rp.applicationInfo.uid=readerUid;shadow.installPackage(rp);
            shadow.setPackagesForUid(ownUid,own);shadow.setPackagesForUid(readerUid,reader);
            ShadowBinder.setCallingUid(readerUid);
            IPlanBridge binder=IPlanBridge.Stub.asInterface(service.onBind(new Intent()));
            assertFalse(binder.status().getBoolean("connected"));
            assertEquals("consent_or_excerpt_required",binder.explain("mock","fake excerpt","test",false).getString("status"));
            assertEquals("not_available",binder.models().getString("status"));
            assertEquals("not_available",binder.explain("mock","fake excerpt","test",true).getString("status"));
            assertEquals("signed_out",binder.signOut().getString("status"));
        }finally{controller.destroy();}
    }
}
