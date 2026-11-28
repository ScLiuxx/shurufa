package com.scliuxx.shurufa;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.PersistableBundle;
import android.text.InputType;
import android.view.View;
import android.view.inputmethod.BaseInputConnection;
import android.view.inputmethod.EditorInfo;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import kotlin.Unit;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 36, manifest = Config.NONE, qualifiers = "zh-rCN-w393dp-h852dp-xxhdpi")
public class ReviewRegressionTest {
    @org.junit.After public void resetApplication() {
        ReflectionHelpers.setStaticField(PinyinEngine.class, "instance", null);
    }

    @Test public void solidNumericViewsRebuildWhenEnteringAndLeavingPasswordFields() {
        var context = RuntimeEnvironment.getApplication();
        var keyboard = new KeyboardView(context, ignored -> Unit.INSTANCE, ignored -> Unit.INSTANCE,
                () -> Unit.INSTANCE, () -> Unit.INSTANCE, () -> Unit.INSTANCE, () -> Unit.INSTANCE,
                ignored -> Unit.INSTANCE, false);
        keyboard.update(numeric(false));
        var body = (LinearLayout) keyboard.getChildAt(1);
        assertEquals(5, body.getChildCount());
        keyboard.update(numeric(true));
        assertEquals(4, body.getChildCount());
        assertEquals("⌫", ((TextView) ((LinearLayout) body.getChildAt(3)).getChildAt(0)).getText().toString());
        keyboard.update(numeric(false));
        assertEquals(5, body.getChildCount());
    }

    @Test public void modeSwitchesWaitForAlreadyRequestedCommit() throws Exception {
        for (String action : List.of("symbols", "lang")) {
            var ime = createIme();
            setPolicy(ime, EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
            var output = new ArrayList<String>();
            connect(ime, output, true);
            ReflectionHelpers.setField(ime, "pinyin", "ni");
            ReflectionHelpers.setField(ime, "pendingFirst", true);
            press(ime, action);
            assertEquals("ni", ReflectionHelpers.<String>getField(ime, "pinyin"));
            assertEquals(KeyboardMode.PINYIN, ReflectionHelpers.getField(ime, "mode"));
            receiveCandidate(ime);
            assertEquals(List.of("你"), output);
            assertEquals(action.equals("symbols") ? KeyboardMode.SYMBOLS : KeyboardMode.LATIN,
                    ReflectionHelpers.getField(ime, "mode"));
        }
    }

    @Test public void rejectedCommitsLeaveCandidateAndRawPinyinAvailable() {
        for (var items : List.of(List.of(new PinyinCandidate("你", 2)), List.<PinyinCandidate>of())) {
            var ime = createIme();
            var attempts = new ArrayList<String>();
            connect(ime, attempts, false);
            ReflectionHelpers.setField(ime, "pinyin", "ni");
            ReflectionHelpers.setField(ime, "candidates", items);
            ReflectionHelpers.setField(ime, "resultsRevision", 0);
            press(ime, "，");
            assertEquals(List.of(items.isEmpty() ? "ni" : "你"), attempts);
            assertEquals("ni", ReflectionHelpers.<String>getField(ime, "pinyin"));
        }
    }

    @Test public void clipboardPastesTemporarilyInPrivateEditorAndRemembersInNormalEditor() {
        var context = RuntimeEnvironment.getApplication();
        var store = context.getSharedPreferences("clipboard_history", Context.MODE_PRIVATE);
        var clipboard = context.getSystemService(ClipboardManager.class);
        clipboard.setPrimaryClip(ClipData.newPlainText("sample", "临时"));
        var ime = createIme();
        var pasted = new ArrayList<String>();
        connect(ime, pasted, true);
        ReflectionHelpers.setField(ime, "inputViewActive", true);
        setPolicy(ime, EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        clipboard(ime, ClipboardAction.Toggle.INSTANCE);
        var panel = ReflectionHelpers.<ClipboardPanel>getField(ime, "clipboard");
        assertEquals("临时", panel.getCurrent());
        clipboard(ime, ClipboardAction.SaveCurrent.INSTANCE);
        clipboard(ime, new ClipboardAction.Paste("临时"));
        assertEquals(List.of("临时"), pasted);
        assertFalse(store.contains("entries"));

        setPolicy(ime, 0);
        clipboard(ime, ClipboardAction.Toggle.INSTANCE);
        clipboard(ime, new ClipboardAction.Paste("临时"));
        assertEquals(List.of("临时", "临时"), pasted);
        assertTrue(store.contains("encrypted"));
        assertFalse(store.getString("encrypted", "").contains("临时"));
    }

    @Test public void sensitiveClipboardDoesNotPopulateCurrentOrHistory() {
        var context = RuntimeEnvironment.getApplication();
        var clip = ClipData.newPlainText("example", "不应保存");
        var settings = new PersistableBundle();
        settings.putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true);
        clip.getDescription().setExtras(settings);
        context.getSystemService(ClipboardManager.class).setPrimaryClip(clip);
        var ime = createIme();
        setPolicy(ime, 0);
        ReflectionHelpers.setField(ime, "inputViewActive", true);
        clipboard(ime, ClipboardAction.Toggle.INSTANCE);
        var panel = ReflectionHelpers.<ClipboardPanel>getField(ime, "clipboard");
        assertNull(panel.getCurrent());
        assertTrue(panel.getHistory().isEmpty());
    }

    @Test public void pasteKeepsPendingPinyinInFrontOfClipboardContent() throws Exception {
        var context = RuntimeEnvironment.getApplication();
        context.getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("sample", "样例"));
        var ime = createIme();
        var output = new ArrayList<String>();
        connect(ime, output, true);
        setPolicy(ime, EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        ReflectionHelpers.setField(ime, "inputViewActive", true);
        ReflectionHelpers.setField(ime, "pinyin", "ni");
        clipboard(ime, ClipboardAction.Toggle.INSTANCE);
        clipboard(ime, new ClipboardAction.Paste("样例"));
        assertTrue(output.isEmpty());
        receiveCandidate(ime);
        assertEquals(List.of("你", "样例"), output);
    }

    @Test public void clearingLearningDoesNotClaimSuccessWithRemainingDatabaseFiles() throws Exception {
        var context = RuntimeEnvironment.getApplication();
        var path = context.getNoBackupFilesDir().toPath();
        java.nio.file.Files.write(path.resolve("learned.db"), "sample".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        java.nio.file.Files.createDirectory(path.resolve("learned.db-wal"));
        java.nio.file.Files.write(path.resolve("learned.db-wal/failure"), "sample".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var engine = PinyinEngine.Companion.get(context);
        assertFalse(clearLearning(engine));
        java.nio.file.Files.delete(path.resolve("learned.db-wal/failure"));
        assertTrue(clearLearning(engine));
    }

    private static boolean clearLearning(PinyinEngine engine) throws InterruptedException {
        var result = new java.util.concurrent.atomic.AtomicReference<Boolean>();
        engine.clearLearning(success -> { result.set(success); return Unit.INSTANCE; });
        long deadline = System.nanoTime() + 5_000_000_000L;
        while (result.get() == null && System.nanoTime() < deadline) {
            Thread.sleep(5);
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
        }
        assertNotNull(result.get());
        return result.get();
    }

    private static void receiveCandidate(OfflineIme ime) throws Exception {
        ReflectionHelpers.callInstanceMethod(ime, "receiveCandidates",
                ClassParameter.from(int.class, 0),
                ClassParameter.from(List.class, List.of(new PinyinCandidate("你", 2))));
    }

    private static KeyboardState numeric(boolean password) {
        return new KeyboardState(KeyboardMode.NUMERIC, Shift.LOWER, password, false, "", List.of(),
                false, false, false, "↵", false, false, false, 1f, KeyboardMaterial.SOLID,
                false, false, null, !password, false, false);
    }

    private static OfflineIme createIme() {
        var context = RuntimeEnvironment.getApplication();
        var ime = new OfflineIme();
        ReflectionHelpers.callInstanceMethod(ime, "attachBaseContext", ClassParameter.from(Context.class, context));
        ReflectionHelpers.setField(ime, "active", true);
        ReflectionHelpers.setField(ime, "engine", PinyinEngine.Companion.get(context));
        setPolicy(ime, EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        var key = new javax.crypto.spec.SecretKeySpec(new byte[32], "AES");
        var history = new ClipboardHistory(context, () -> key, System::currentTimeMillis);
        ReflectionHelpers.setField(ime, "clipboardHistory$delegate", kotlin.LazyKt.lazyOf(history));
        return ime;
    }

    private static void setPolicy(OfflineIme ime, int options) {
        ReflectionHelpers.setField(ime, "policy", EditorPolicy.Companion.from(InputType.TYPE_CLASS_TEXT, options, 0, null));
    }

    private static void connect(OfflineIme ime, List<String> attempted, boolean accept) {
        var view = new View(RuntimeEnvironment.getApplication());
        ReflectionHelpers.setField(ime, "mStartedInputConnection", new BaseInputConnection(view, false) {
            @Override public boolean commitText(CharSequence text, int newCursorPosition) {
                attempted.add(text.toString());
                return accept;
            }
        });
    }

    private static void press(OfflineIme ime, String key) {
        ReflectionHelpers.callInstanceMethod(ime, "press", ClassParameter.from(String.class, key));
    }

    private static void clipboard(OfflineIme ime, ClipboardAction action) {
        ReflectionHelpers.callInstanceMethod(ime, "handleClipboard", ClassParameter.from(ClipboardAction.class, action));
    }
}
