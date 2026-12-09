package io.github.psxrecomp.android;

import android.os.Bundle;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;

import org.libsdl.app.SDLActivity;

/**
 * SDLActivity hosting the PSXRecomp runtime (libmain.so, entry SDL_main).
 * SDL loads libSDL3.so first: its JNI entry points register the Java side
 * before SDL_main runs on the SDL thread.
 *
 * Adds the on-screen pad over SDL's surface, keeps the screen on and hides
 * the system bars while playing.
 */
public class GameActivity extends SDLActivity {
    static final String EXTRA_DISC = "io.github.psxrecomp.android.DISC";

    private TouchControlsView touchControls;

    @Override
    protected String[] getLibraries() {
        return new String[] {"SDL3", "main"};
    }

    @Override
    protected String[] getArguments() {
        String disc = getIntent().getStringExtra(EXTRA_DISC);
        if (disc == null || disc.isEmpty()) {
            return new String[] {"--no-launcher", "--renderer", "software"};
        }
        // Software rendering first: the OpenGL backend targets desktop GL.
        return new String[] {"--no-launcher", "--renderer", "software", "--disc", disc};
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (mLayout != null) {
            touchControls = new TouchControlsView(this);
            mLayout.addView(touchControls, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
    }

    @Override
    protected void onPause() {
        if (touchControls != null) touchControls.releaseAll();
        super.onPause();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemBars();
    }

    private void hideSystemBars() {
        WindowInsetsController controller = getWindow().getInsetsController();
        if (controller == null) return;
        controller.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
        controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
    }
}
