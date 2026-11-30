package com.termux.app.terminal;

import android.annotation.SuppressLint;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.StyleSpan;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;

import com.termux.R;
import com.termux.app.TermuxActivity;
import com.termux.shared.termux.shell.command.runner.terminal.TermuxSession;
import com.termux.shared.theme.NightMode;
import com.termux.shared.theme.ThemeUtils;
import com.termux.terminal.TerminalSession;

import java.util.List;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

public class TermuxSessionsListViewController extends ArrayAdapter<TermuxSession> implements AdapterView.OnItemClickListener, AdapterView.OnItemLongClickListener {

    final TermuxActivity mActivity;

    final StyleSpan boldSpan = new StyleSpan(Typeface.BOLD);
    final StyleSpan italicSpan = new StyleSpan(Typeface.ITALIC);

    public TermuxSessionsListViewController(TermuxActivity activity, List<TermuxSession> sessionList) {
        super(activity.getApplicationContext(), R.layout.item_terminal_sessions_list, sessionList);
        this.mActivity = activity;
    }

    @SuppressLint("SetTextI18n")
    @NonNull
    @Override
    public View getView(int position, View convertView, @NonNull ViewGroup parent) {
        View sessionRowView = convertView;
        if (sessionRowView == null) {
            LayoutInflater inflater = mActivity.getLayoutInflater();
            sessionRowView = inflater.inflate(R.layout.item_terminal_sessions_list, parent, false);
        }

        TextView sessionTitleView = sessionRowView.findViewById(R.id.session_title);

        TerminalSession sessionAtRow = getItem(position).getTerminalSession();
        if (sessionAtRow == null) {
            sessionTitleView.setText("null session");
            return sessionRowView;
        }

        boolean shouldEnableDarkTheme = ThemeUtils.shouldEnableDarkTheme(mActivity, NightMode.getAppNightMode().getName());

        if (shouldEnableDarkTheme) {
            sessionTitleView.setBackground(
                ContextCompat.getDrawable(mActivity, R.drawable.session_background_black_selected)
            );
        }

        String name = sessionAtRow.mSessionName;
        String sessionTitle = sessionAtRow.getTitle();

        String numberPart = "[" + (position + 1) + "] ";
        String sessionNamePart = (TextUtils.isEmpty(name) ? "" : name);
        String sessionTitlePart = (TextUtils.isEmpty(sessionTitle) ? "" : ((sessionNamePart.isEmpty() ? "" : "\n") + sessionTitle));

        String fullSessionTitle = numberPart + sessionNamePart + sessionTitlePart;
        SpannableString fullSessionTitleStyled = new SpannableString(fullSessionTitle);
        fullSessionTitleStyled.setSpan(boldSpan, 0, numberPart.length() + sessionNamePart.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        fullSessionTitleStyled.setSpan(italicSpan, numberPart.length() + sessionNamePart.length(), fullSessionTitle.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);

        sessionTitleView.setText(fullSessionTitleStyled);

        boolean sessionRunning = sessionAtRow.isRunning();

        if (sessionRunning) {
            sessionTitleView.setPaintFlags(sessionTitleView.getPaintFlags() & ~Paint.STRIKE_THRU_TEXT_FLAG);
        } else {
            sessionTitleView.setPaintFlags(sessionTitleView.getPaintFlags() | Paint.STRIKE_THRU_TEXT_FLAG);
        }
        int defaultColor = shouldEnableDarkTheme ? Color.WHITE : Color.BLACK;
        int color = sessionRunning || sessionAtRow.getExitStatus() == 0 ? defaultColor : Color.RED;
        sessionTitleView.setTextColor(color);
        return sessionRowView;
    }

    @Override
    public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
        TermuxSession clickedSession = getItem(position);
        mActivity.getTermuxTerminalSessionClient().setCurrentSession(clickedSession.getTerminalSession());
        mActivity.getDrawer().closeDrawers();
    }

    @Override
    public boolean onItemLongClick(AdapterView<?> parent, View view, int position, long id) {
        final TermuxSession selectedSession = getItem(position);
        if (selectedSession == null || selectedSession.getTerminalSession() == null) return false;
        showSessionContextMenu(selectedSession.getTerminalSession());
        return true;
    }

    /**
     * Shows the session long-press menu in the same AlertDialog list style as the file manager
     * context menu. Items: Rename, Export transcript, End session.
     */
    private void showSessionContextMenu(final TerminalSession session) {
        final TermuxTerminalSessionActivityClient client = mActivity.getTermuxTerminalSessionClient();
        if (client == null) return;

        final String[] items = new String[]{
            mActivity.getString(R.string.action_rename),
            mActivity.getString(R.string.action_export_session_transcript),
            mActivity.getString(R.string.action_end_session)
        };

        // Material 对话框：跟随日/夜切换，按钮色取 materialAlertDialogTheme 的
        // colorPrimary。框架 AlertDialog 在深色下会用 #212121 画按钮，看不见。
        new MaterialAlertDialogBuilder(mActivity)
            .setTitle(sessionMenuTitle(session))
            .setItems(items, (dialog, which) -> {
                switch (TermuxSessionMenuActions.actionAt(which)) {
                    case TermuxSessionMenuActions.ACTION_RENAME:
                        client.renameSession(session);
                        break;
                    case TermuxSessionMenuActions.ACTION_EXPORT_TRANSCRIPT:
                        client.exportSessionTranscript(session);
                        break;
                    case TermuxSessionMenuActions.ACTION_END_SESSION:
                        showEndSessionConfirmation(session, client);
                        break;
                    default:
                        break;
                }
            })
            .show();
    }

    private void showEndSessionConfirmation(final TerminalSession session,
                                            final TermuxTerminalSessionActivityClient client) {
        androidx.appcompat.app.AlertDialog dialog = new MaterialAlertDialogBuilder(mActivity)
            .setTitle(R.string.title_end_session)
            .setMessage(mActivity.getString(R.string.msg_confirm_end_session, sessionMenuTitle(session)))
            .setPositiveButton(R.string.action_end_session, (clicked, which) -> client.endSession(session))
            .setNegativeButton(android.R.string.cancel, null)
            .create();
        // 按钮色直接钉成当前模式的强调色（浅色 #4176E6 / 深色 #7AAAFF）：Material 的
        // 默认取值在本项目的浅色基主题里始终是近黑的 #212121，深色对话框上看不见。
        dialog.setOnShowListener(ignored -> tintDialogButtons(dialog));
        dialog.show();
    }

    /** 把对话框两个按钮的文字色设成主题强调色，深浅模式下都够对比。 */
    static void tintDialogButtons(androidx.appcompat.app.AlertDialog dialog) {
        int color = dialog.getContext().getColor(com.termux.R.color.kilux_workspace_active);
        android.widget.Button positive = dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE);
        if (positive != null) positive.setTextColor(color);
        android.widget.Button negative = dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_NEGATIVE);
        if (negative != null) negative.setTextColor(color);
    }

    private String sessionMenuTitle(TerminalSession session) {
        return TermuxSessionMenuActions.dialogTitle(
            session.mSessionName, session.getTitle(),
            mActivity.getString(R.string.title_session_menu_fallback));
    }

}
