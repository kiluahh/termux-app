package com.termux.app;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.termux.R;

import java.util.List;

/**
 * 正文末尾的「N 个链接」卡片：点开列出正文里引用过的网址，再点一行用浏览器打开。
 *
 * <p>卡片本身是普通的下标芯片（{@code bg_chip}），样式跟首屏工作区标签一致；
 * 列表用系统对话框，没有额外的新样式。
 */
final class KiluxSources {

    private KiluxSources() {
    }

    /** 卡片标题，例如「3 个链接」。 */
    static String label(int count) {
        return count + " 个链接";
    }

    /** 列表里每行的域名；拿不到就退回整条链接。 */
    static String host(String url) {
        if (url == null) return "";
        int scheme = url.indexOf("://");
        String rest = scheme < 0 ? url : url.substring(scheme + 3);
        int at = rest.indexOf('@');
        if (at >= 0) rest = rest.substring(at + 1);
        int stop = rest.length();
        for (char stopChar : new char[] {'/', '?', '#'}) {
            int found = rest.indexOf(stopChar);
            if (found >= 0 && found < stop) stop = found;
        }
        String host = rest.substring(0, stop);
        return host.isEmpty() ? url : host;
    }

    static void show(Context context, List<String> links) {
        if (context == null || links == null || links.isEmpty()) return;

        LinearLayout list = new LinearLayout(context);
        list.setOrientation(LinearLayout.VERTICAL);
        int pad = KiluxFormKit.dp(context, 8);
        list.setPadding(0, pad, 0, pad);

        ScrollView scroll = new ScrollView(context);
        scroll.addView(list);

        AlertDialog dialog = new AlertDialog.Builder(context)
            .setTitle("引用链接")
            .setView(scroll)
            .setNegativeButton("关闭", null)
            .create();

        for (String link : links) {
            list.addView(row(context, dialog, link));
        }
        dialog.show();
    }

    private static View row(Context context, AlertDialog dialog, String link) {
        TextView host = KiluxFormKit.text(context, host(link), 13,
            KiluxFormKit.color(context, R.color.kilux_text), true);
        TextView url = KiluxFormKit.text(context, link, 12,
            KiluxFormKit.color(context, R.color.kilux_tertiary), false);
        url.setSingleLine(true);
        url.setEllipsize(TextUtils.TruncateAt.MIDDLE);

        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.VERTICAL);
        int start = KiluxFormKit.dp(context, 20);
        int top = KiluxFormKit.dp(context, 10);
        row.setPadding(start, top, start, top);
        row.setBackgroundResource(R.drawable.bg_menu_row);
        row.setLayoutParams(new ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        row.addView(host);
        row.addView(url);
        row.setOnClickListener(view -> {
            dialog.dismiss();
            open(context, link);
        });
        return row;
    }

    /** 用系统浏览器打开；打不开时明确说一声，不留一个没反应的点击。 */
    private static void open(Context context, String link) {
        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(link));
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            context.startActivity(intent);
        } catch (ActivityNotFoundException error) {
            Toast.makeText(context, "没有可用的浏览器", Toast.LENGTH_SHORT).show();
        } catch (Exception error) {
            Toast.makeText(context, "打不开这条链接", Toast.LENGTH_SHORT).show();
        }
    }
}
