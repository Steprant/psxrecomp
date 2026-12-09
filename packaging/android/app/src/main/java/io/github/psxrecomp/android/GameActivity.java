package io.github.psxrecomp.android;

import org.libsdl.app.SDLActivity;

/**
 * SDLActivity hosting the PSXRecomp runtime (libmain.so, entry SDL_main).
 * SDL loads libSDL3.so first: its JNI entry points register the Java side
 * before SDL_main runs on the SDL thread.
 */
public class GameActivity extends SDLActivity {
    static final String EXTRA_DISC = "io.github.psxrecomp.android.DISC";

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
}
