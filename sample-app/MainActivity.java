package com.github.shehans.rustandroid.sample;

import android.app.Activity;
import android.os.Bundle;
import android.util.Log;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.File;

public final class MainActivity extends Activity {
    private static final String TAG = "RustAndroidSample";

    private static native int runRust();
    private static native String deviceSpecs();

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        TextView result = new TextView(this);
        result.setGravity(Gravity.CENTER);
        result.setTextSize(20);
        result.setPadding(24, 24, 24, 24);
        Button runAgain = new Button(this);
        runAgain.setText("Run Rust Again");
        runAgain.setEnabled(false);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setGravity(Gravity.CENTER);
        layout.addView(result);
        layout.addView(runAgain);
        setContentView(layout);

        String path = getIntent().getStringExtra("rust_android_library");
        if (path == null || !path.matches("rust-android/lib[A-Za-z0-9_]+\\.so")) {
            result.setText("Launch this sample from the Rust Android tool window.");
            return;
        }

        try {
            System.load(new File(getFilesDir(), path).getAbsolutePath());
            runAgain.setOnClickListener(view -> invokeRust(result));
            runAgain.setEnabled(true);
            invokeRust(result);
        } catch (LinkageError | RuntimeException error) {
            showError(result, error);
        }
    }

    private void invokeRust(TextView result) {
        try {
            String message = "Rust returned " + runRust();
            String specs = readDeviceSpecs();
            if (specs != null) {
                message += "\n\n" + specs;
            }
            result.setText(message);
            Log.i(TAG, message);
        } catch (LinkageError | RuntimeException error) {
            showError(result, error);
        }
    }

    private String readDeviceSpecs() {
        try {
            return deviceSpecs();
        } catch (UnsatisfiedLinkError ignored) {
            // Older sample libraries only export runRust().
            return null;
        }
    }

    private void showError(TextView result, Throwable error) {
        result.setText("Could not run the Rust library\n" + error.getMessage());
        Log.e(TAG, "Native call failed", error);
    }
}
