package io.github.psxrecomp.android;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Launcher: prepares the runtime files, lets the player choose a disc image
 * (a .chd, or a .cue with its .bin files) through the Android file picker,
 * copies it into app storage and starts {@link GameActivity}.
 *
 * Automated tests may pass an absolute image path in
 * {@link GameActivity#EXTRA_DISC} to skip the picker.
 */
public class DiscPickerActivity extends Activity {
    private static final int REQUEST_DISC = 1;

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private TextView status;
    private Button choose;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(buildLayout());
        String disc = getIntent().getStringExtra(GameActivity.EXTRA_DISC);
        busy(getString(R.string.picker_preparing));
        worker.execute(() -> {
            try {
                RuntimeFiles.prepare(this);
                main.post(() -> {
                    if (disc != null && !disc.isEmpty()) start(new File(disc));
                    else idle(getString(R.string.picker_hint));
                });
            } catch (Exception e) {
                main.post(() -> idle(getString(R.string.picker_error_runtime, e.getMessage())));
            }
        });
    }

    @Override
    protected void onDestroy() {
        worker.shutdown();
        super.onDestroy();
    }

    private LinearLayout buildLayout() {
        int pad = dp(24);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setPadding(pad, pad, pad, pad);
        root.setBackgroundColor(Color.rgb(28, 28, 34));

        TextView title = new TextView(this);
        title.setText(R.string.picker_title);
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        status = new TextView(this);
        status.setTextColor(Color.rgb(200, 200, 220));
        status.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        status.setGravity(Gravity.CENTER);
        status.setPadding(0, dp(16), 0, dp(16));
        root.addView(status);

        choose = new Button(this);
        choose.setText(R.string.picker_button);
        choose.setOnClickListener(v -> pick());
        root.addView(choose);
        return root;
    }

    private int dp(int value) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                getResources().getDisplayMetrics());
    }

    private void busy(String text) {
        status.setText(text);
        choose.setEnabled(false);
    }

    private void idle(String text) {
        status.setText(text);
        choose.setEnabled(true);
    }

    private void pick() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        startActivityForResult(intent, REQUEST_DISC);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_DISC || resultCode != RESULT_OK || data == null) return;
        List<Uri> uris = new ArrayList<>();
        ClipData clip = data.getClipData();
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) uris.add(clip.getItemAt(i).getUri());
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }
        if (uris.isEmpty()) return;
        busy(getString(R.string.picker_copying));
        worker.execute(() -> {
            try {
                File image = DiscImport.importSelection(this, uris);
                main.post(() -> start(image));
            } catch (DiscImport.SelectionException e) {
                String text = e.missing == null
                        ? getString(R.string.picker_error_no_disc)
                        : getString(R.string.picker_error_missing_bin, e.missing);
                main.post(() -> idle(text));
            } catch (Exception e) {
                main.post(() -> idle(getString(R.string.picker_error_io, e.getMessage())));
            }
        });
    }

    private void start(File image) {
        Intent intent = new Intent(this, GameActivity.class);
        intent.putExtra(GameActivity.EXTRA_DISC, image.getAbsolutePath());
        startActivity(intent);
        idle(getString(R.string.picker_hint));
    }
}
