package com.ss.android.ugc.aweme.live;

import android.app.Activity;
import android.content.Context;

/** Named LIVE context for attached fixture Views; never launches a host Activity. */
public final class LivePlayActivity extends Activity {
    public LivePlayActivity(Context fixtureContext) {
        attachBaseContext(fixtureContext);
    }
}
