package com.callscribe.app.shizuku;

import android.os.Bundle;
import android.os.ParcelFileDescriptor;

interface IShellRecorder {
    Bundle start(in int[] sources, in ParcelFileDescriptor output, int sampleRate, IBinder owner) = 0;
    Bundle getStatus() = 1;
    Bundle stop() = 2;
    void destroy() = 16777114;
}
