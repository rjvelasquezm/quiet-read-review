package com.quietpixel.planbridge;
import android.os.Bundle;
interface IPlanBridge {
    Bundle status();
    Bundle beginSignIn(boolean newAccount);
    void cancelSignIn();
    Bundle models();
    Bundle explain(String model, String excerpt, String question, boolean explicitConsent);
    Bundle signOut();
}
