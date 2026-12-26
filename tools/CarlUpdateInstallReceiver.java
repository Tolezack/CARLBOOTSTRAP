package git.artdeell.dnbootstrap;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Receives PackageInstaller's asynchronous result for a launcher self-update. */
public final class CarlUpdateInstallReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !"org.carlbootstrap.arm64test.CARL_UPDATE_INSTALL_STATUS".equals(intent.getAction())) {
            return;
        }
        CarlUpdateManager.onInstallStatus(context, intent);
    }
}
