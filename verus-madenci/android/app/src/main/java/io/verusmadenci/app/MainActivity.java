package io.verusmadenci.app;

import android.os.Bundle;
import androidx.activity.EdgeToEdge;
import com.getcapacitor.BridgeActivity;
import io.verusmadenci.app.miner.MinerPlugin;

public class MainActivity extends BridgeActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        // Yerel (uygulama içi) Kotlin eklentisi, köprü oluşmadan önce kaydedilmeli.
        registerPlugin(MinerPlugin.class);
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
    }
}
