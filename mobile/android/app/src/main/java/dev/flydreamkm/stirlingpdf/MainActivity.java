package dev.flydreamkm.stirlingpdf;

import android.os.Bundle;
import androidx.activity.EdgeToEdge;
import com.getcapacitor.BridgeActivity;
import dev.flydreamkm.stirlingpdf.plugin.PdfToolsPlugin;
import dev.flydreamkm.stirlingpdf.plugin.RemoteToolsPlugin;

public class MainActivity extends BridgeActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        // Capacitor requires custom plugins to be registered before BridgeActivity.onCreate loads the bridge.
        registerPlugin(PdfToolsPlugin.class);
        registerPlugin(RemoteToolsPlugin.class);
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
    }
}
