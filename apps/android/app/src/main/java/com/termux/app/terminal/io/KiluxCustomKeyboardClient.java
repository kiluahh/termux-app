package com.termux.app.terminal.io;

import android.view.View;

import com.google.android.material.button.MaterialButton;
import com.termux.app.TermuxActivity;
import com.termux.shared.termux.extrakeys.ExtraKeyButton;
import com.termux.shared.termux.extrakeys.ExtraKeysView;
import com.termux.terminal.TerminalSession;

/**
 * Writes the key content of the custom keyboard page to the current terminal session.
 *
 * <p>Unlike the extra keys page there are no CTRL/ALT/SHIFT/FN modifiers: the button key is the
 * literal text to send (already including the optional trailing carriage return). Blank keys are
 * inert.
 */
public class KiluxCustomKeyboardClient implements ExtraKeysView.IExtraKeysView {

    private final TermuxActivity mActivity;

    public KiluxCustomKeyboardClient(TermuxActivity activity) {
        mActivity = activity;
    }

    @Override
    public void onExtraKeyButtonClick(View view, ExtraKeyButton buttonInfo, MaterialButton button) {
        String text = buttonInfo.getKey();
        if (text == null || text.isEmpty()) return;

        TerminalSession session = mActivity.getCurrentSession();
        if (session == null || !session.isRunning()) return;

        session.write(text);
    }

    @Override
    public boolean performExtraKeyButtonHapticFeedback(View view, ExtraKeyButton buttonInfo,
                                                      MaterialButton button) {
        return false;
    }

}
