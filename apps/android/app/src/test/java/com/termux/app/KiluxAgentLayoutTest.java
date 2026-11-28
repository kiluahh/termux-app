package com.termux.app;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.res.XmlResourceParser;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.view.ContextThemeWrapper;

import com.termux.R;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.xmlpull.v1.XmlPullParser;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class KiluxAgentLayoutTest {

    /**
     * The terminal splash must not be a direct child of DrawerLayout: adding a
     * full-screen view there leaves the drawer's drag helper swallowing taps
     * after returning from Termux. It belongs in the wrapping FrameLayout.
     */
    private View inflateRoot() {
        Context context = new ContextThemeWrapper(
            RuntimeEnvironment.getApplication(),
            R.style.Theme_TermuxApp_DayNight_NoActionBar);
        return LayoutInflater.from(context).inflate(R.layout.activity_kilux_agent, null);
    }

    @Test
    public void terminalSplashIsOutsideTheDrawer() {
        View root = inflateRoot();
        View drawer = root.findViewById(R.id.kilux_drawer);
        View splash = root.findViewById(R.id.kilux_terminal_splash);
        assertNotNull(drawer);
        assertNotNull(splash);
        assertFalse("splash must not live inside DrawerLayout", splash.getParent() == drawer);
        assertNotNull("splash should be attached to the wrapping container", splash.getParent());
        assertTrue(splash.getParent() instanceof FrameLayout);
    }

    /**
     * Built-in capabilities are chosen by the Agent preset, not by a per-card
     * switch: the capability card must not carry a switch slot or a
     * "disabled" label that the settings page can no longer change.
     */
    @Test
    public void capabilityCardHasNoSwitch() {
        Context context = new ContextThemeWrapper(
            RuntimeEnvironment.getApplication(),
            R.style.Theme_TermuxApp_DayNight_NoActionBar);
        int switchId = context.getResources().getIdentifier(
            "kilux_capability_switch", "id", context.getPackageName());
        int disabledId = context.getResources().getIdentifier(
            "kilux_capability_disabled", "id", context.getPackageName());
        assertEquals(0, switchId);
        assertEquals(0, disabledId);
    }

    /**
     * Every Agent preset card must expose a configuration viewer, matching
     * DSH's "View configuration" control on each preset card.
     */
    @Test
    public void presetCardHasAConfigurationAction() {
        Context context = new ContextThemeWrapper(
            RuntimeEnvironment.getApplication(),
            R.style.Theme_TermuxApp_DayNight_NoActionBar);
        int configId = context.getResources().getIdentifier(
            "kilux_preset_config", "id", context.getPackageName());
        assertTrue("preset card needs a view-configuration control", configId != 0);
        View card = LayoutInflater.from(context).inflate(R.layout.item_preset, null);
        assertNotNull(card.findViewById(configId));
    }

    /**
     * The new-session hero (the Kilux wordmark and the two chips under it) must
     * sit on the screen's horizontal center. The wordmark used to carry a
     * leftover 10dp start margin from the removed fish icon, which pushed it
     * visibly right of center.
     */
    @Test
    public void emptyHeroIsHorizontallyCentered() {
        View root = inflateRoot();
        LinearLayout empty = root.findViewById(R.id.kilux_empty);
        assertNotNull(empty);
        assertEquals(Gravity.CENTER_HORIZONTAL,
            empty.getGravity() & Gravity.CENTER_HORIZONTAL);

        LinearLayout wordmarkRow = (LinearLayout) empty.getChildAt(0);
        TextView wordmark = (TextView) wordmarkRow.getChildAt(0);
        assertEquals("Kilux", wordmark.getText().toString());
        ViewGroup.MarginLayoutParams wordmarkParams =
            (ViewGroup.MarginLayoutParams) wordmark.getLayoutParams();
        assertEquals("wordmark must not carry an asymmetric start inset",
            0, wordmarkParams.getMarginStart());

        LinearLayout chipsRow = (LinearLayout) empty.getChildAt(1);
        assertEquals(Gravity.CENTER_HORIZONTAL,
            ((LinearLayout.LayoutParams) wordmarkRow.getLayoutParams()).gravity);
        assertEquals(Gravity.CENTER_HORIZONTAL,
            ((LinearLayout.LayoutParams) chipsRow.getLayoutParams()).gravity);
    }

    /**
     * The composer seat is now a docked panel instead of a floating card. The
     * panel is inset by the same 16dp as the transcript, so its width equals
     * the card's, and it carries the 28dp radius on its top corners only and
     * runs square-cornered to the window floor. The panel itself draws no
     * border: the hairline belongs to the rounded card, which keeps its frame
     * and shadow and sits flush at the panel's top edge.
     */
    @Test
    public void composerSeatIsABorderlessDockedPanelUnderTheFramedCard() {
        Context context = new ContextThemeWrapper(
            RuntimeEnvironment.getApplication(),
            R.style.Theme_TermuxApp_DayNight_NoActionBar);
        View root = inflateRoot();
        LinearLayout stack = root.findViewById(R.id.kilux_bottom_stack);
        assertNotNull(stack);
        assertEquals("running status, approval card and composer are the bottom stack",
            3, stack.getChildCount());
        assertEquals("the running status is pinned above them, outside the transcript",
            R.id.kilux_running_status, stack.getChildAt(0).getId());
        assertEquals("the running status starts hidden", View.GONE,
            stack.getChildAt(0).getVisibility());
        assertEquals(R.id.kilux_approval, stack.getChildAt(1).getId());

        View composer = stack.getChildAt(stack.getChildCount() - 1);
        Drawable seat = composer.getBackground();
        assertNotNull("composer must paint the seat, which is what cuts the text",
            seat);
        assertTrue("the seat is a plain fill, not a framed sheet: the border "
                + "belongs to the card", seat instanceof GradientDrawable);
        assertArrayEquals("only the top corners are rounded",
            new float[]{28f, 28f, 28f, 28f, 0f, 0f, 0f, 0f},
            cornerRadii(seat), 0.01f);
        assertEquals("the seat fill is the page color used to cut the transcript",
            context.getColor(R.color.kilux_page),
            ((GradientDrawable) seat).getColor().getDefaultColor());

        assertEquals("composer root must not pad above the card, or the cut line "
                + "would sit above the card's upper edge",
            0, composer.getPaddingTop());
        ViewGroup.MarginLayoutParams seatParams =
            (ViewGroup.MarginLayoutParams) composer.getLayoutParams();
        int dp16 = Math.round(16 * root.getResources().getDisplayMetrics().density);
        assertEquals("the seat is inset like the transcript, so the panel width "
                + "equals the card width", dp16, seatParams.getMarginStart());
        assertEquals(dp16, seatParams.getMarginEnd());
        assertEquals("the seat must reach the window floor", 0, seatParams.bottomMargin);
        assertEquals("the seat carries the side inset instead of padding",
            0, composer.getPaddingStart());

        View card = ((ViewGroup) composer).getChildAt(0);
        assertNotNull("the rounded card keeps its own frame and shadow",
            card.getBackground());
        assertEquals("the card must sit flush against the composer root's top",
            0, ((ViewGroup.MarginLayoutParams) card.getLayoutParams()).topMargin);

        // Resting clearance is transcript padding only; scrolling adds nothing
        // above the seat, so text disappears exactly at the seat's top edge.
        assertEquals(16 * root.getResources().getDisplayMetrics().density,
            root.<View>findViewById(R.id.kilux_transcript).getPaddingBottom(), 0.5f);
    }

    /** Corner radii as [tl, tl, tr, tr, br, br, bl, bl], matching getCornerRadii. */
    private static float[] cornerRadii(Drawable drawable) {
        assertTrue("seat fill must be a shape drawable",
            drawable instanceof GradientDrawable);
        return ((GradientDrawable) drawable).getCornerRadii();
    }

    /**
     * The new-session hero is anchored to the top and positioned at runtime on
     * the golden line (the wordmark bottom). Centering it left the wordmark
     * around the middle of the screen, which reads too low.
     */
    @Test
    public void emptyHeroIsAnchoredToTheTop() {
        View root = inflateRoot();
        LinearLayout empty = root.findViewById(R.id.kilux_empty);
        assertNotNull(empty);
        ViewGroup.LayoutParams params = empty.getLayoutParams();
        assertTrue(params instanceof FrameLayout.LayoutParams);
        assertEquals("hero must be laid out from the top, not centered",
            Gravity.TOP, ((FrameLayout.LayoutParams) params).gravity);

        TextView wordmark = root.findViewById(R.id.kilux_hero_wordmark);
        assertNotNull("hero wordmark needs an id for the golden-line placement", wordmark);
        assertEquals("Kilux", wordmark.getText().toString());
    }

    /**
     * Phones have a system back gesture and the drawer itself is swipeable, so
     * the top-right "collapse sidebar" button is redundant. It must not be in
     * the drawer at all.
     */
    @Test
    public void drawerHasNoCollapseButton() {
        Context context = new ContextThemeWrapper(
            RuntimeEnvironment.getApplication(),
            R.style.Theme_TermuxApp_DayNight_NoActionBar);
        assertEquals(0, context.getResources().getIdentifier(
            "kilux_collapse", "id", context.getPackageName()));
    }

    /**
     * Nav rows (plugins, schedules, terminal) and the settings entry must use a
     * 12dp rounded pressed state, the same radius as the selected session row.
     */
    @Test
    public void navPressFeedbackUsesTheSessionCornerRadius() throws Exception {
        Context context = new ContextThemeWrapper(
            RuntimeEnvironment.getApplication(),
            R.style.Theme_TermuxApp_DayNight_NoActionBar);
        View drawer = LayoutInflater.from(context).inflate(R.layout.view_drawer, null);
        assertTrue(drawer.findViewById(R.id.kilux_nav_plugins).getBackground()
            instanceof RippleDrawable);
        assertTrue(drawer.findViewById(R.id.kilux_nav_terminal).getBackground()
            instanceof RippleDrawable);
        assertTrue(drawer.findViewById(R.id.kilux_settings_entry).getBackground()
            instanceof RippleDrawable);

        XmlResourceParser parser = context.getResources().getXml(R.drawable.bg_nav_ripple);
        String radius = null;
        try {
            int event;
            while ((event = parser.next()) != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG
                    && "corners".equals(parser.getName())) {
                    radius = parser.getAttributeValue(
                        "http://schemas.android.com/apk/res/android", "radius");
                }
            }
        } finally {
            parser.close();
        }
        assertNotNull(radius);
        assertEquals(12f, Float.parseFloat(radius.replaceAll("[^0-9.]", "")), 0.01f);
    }

    /**
     * The composer must float over the transcript: the rounded card sits directly
     * on the conversation, so text stays visible outside its corners instead of
     * a full-width background block hiding it.
     */
    @Test
    public void composerFloatsOverTheTranscript() {
        View root = inflateRoot();
        View transcript = root.findViewById(R.id.kilux_transcript);
        View bottomStack = root.findViewById(R.id.kilux_bottom_stack);
        assertNotNull(transcript);
        assertNotNull(bottomStack);
        assertNotNull("composer should be inside the floating stack",
            bottomStack.findViewById(R.id.kilux_input));
        assertSame("composer and transcript must share one overlay parent",
            transcript.getParent(), bottomStack.getParent());
        ViewGroup parent = (ViewGroup) bottomStack.getParent();
        assertTrue("composer stack must be drawn after the transcript",
            parent.indexOfChild(bottomStack) > parent.indexOfChild(transcript));
    }

    /** DSH 的 toBottom：和转录同一个浮层父容器，默认隐藏。 */
    @Test
    public void backToBottomButtonFloatsOverTheTranscript() {
        View root = inflateRoot();
        View button = root.findViewById(R.id.kilux_jump_bottom);
        assertNotNull(button);
        assertEquals(View.GONE, button.getVisibility());
        assertSame(button.getParent(), root.findViewById(R.id.kilux_transcript).getParent());
    }
}
