package jp.example.slotlog;

import android.os.Bundle;
import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
    @Override
    public void onCreate(Bundle savedInstanceState) {
        registerPlugin(SdOrganizerPlugin.class);
        super.onCreate(savedInstanceState);
    }
}
