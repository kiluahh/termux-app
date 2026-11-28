package com.termux.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** 停止按钮必须直接提交取消请求，不能在 UI 线程上先探测端口。 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class KiluxStopTest {

    /** 端口探测会失败；修复后停止动作根本不该走到这里。 */
    public static class ProbeFailActivity extends KiluxAgentActivity {
        boolean portProbed;

        @Override
        boolean portOpen() {
            portProbed = true;
            return false;
        }
    }

    private static final class RecordingClient extends KiluxClient {
        String cancelled;

        @Override
        void cancel(String session, Callback<Void> callback) {
            cancelled = session;
        }
    }

    @Test
    public void stopRequestsCancellationWithoutProbingThePort() throws Exception {
        ProbeFailActivity activity = Robolectric.buildActivity(ProbeFailActivity.class).get();
        set(activity, "session", "s1");
        // 旧实现失败时会走 recoverKernel；这里只观察它有没有探测端口。
        set(activity, "kernelRestarting", true);
        RecordingClient client = new RecordingClient();
        set(activity, "client", client);

        Method cancelTurn = KiluxAgentActivity.class.getDeclaredMethod("cancelTurn");
        cancelTurn.setAccessible(true);
        cancelTurn.invoke(activity);

        assertFalse("stop must not probe the port on the UI thread", activity.portProbed);
        assertEquals("s1", client.cancelled);
    }

    private static void set(Object target, String name, Object value) throws Exception {
        Class<?> type = target.getClass();
        while (type != null) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                field.set(target, value);
                return;
            } catch (NoSuchFieldException ignored) {
                type = type.getSuperclass();
            }
        }
        throw new NoSuchFieldException(name);
    }
}
