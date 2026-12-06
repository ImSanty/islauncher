package dev.voxelite.launcher.taskbar;

import com.sun.jna.Function;
import com.sun.jna.Native;
import com.sun.jna.Platform;
import com.sun.jna.Pointer;
import com.sun.jna.ptr.PointerByReference;
import com.sun.jna.platform.win32.Guid;
import com.sun.jna.platform.win32.Ole32;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef.HWND;
import javafx.stage.Stage;

/**
 * Taskbar progress (T4.3, D-3): `ITaskbarList3` COM instanciado vía
 * `CoCreateInstance` y llamado por vtable (slots SetProgressValue=11,
 * SetProgressState=12, HrInit=3). Windows-only; cualquier fallo degrada a
 * no-op. `FindWindowW` por el título del stage ('VoxeliteLauncher').
 */
public final class TaskbarProgress {

    private static final String CLSID_TASKBAR_LIST = "{9F109D94-EBB4-403A-B004-3DC70C9B7080}";
    private static final String IID_TASKBAR_LIST3 = "{EA9F7926-69AE-4C55-BE19-B2224FD4339F}";
    private static final int TPF_NOPROGRESS = 0;
    private static final int TPF_INDETERMINATE = 4;

    private static Pointer obj;
    private static boolean ready;

    private TaskbarProgress() {
    }

    /** CoInitializeEx + CoCreateInstance + HrInit; en la thread FX. */
    public static void init() {
        if (ready) {
            return;
        }
        if (!Platform.isWindows()) {
            return;
        }
        try {
            Ole32.INSTANCE.CoInitializeEx(null, 2); // COINIT_MULTITHREADED
            Guid.CLSID clsid = new Guid.CLSID(CLSID_TASKBAR_LIST);
            Guid.IID iid = new Guid.IID(IID_TASKBAR_LIST3);
            PointerByReference ppv = new PointerByReference();
            Ole32.INSTANCE.CoCreateInstance(clsid, null, 1, iid, ppv); // CLSCTX_INPROC_SERVER
            obj = ppv.getValue();
            if (obj == null) {
                return;
            }
            slot(3).invoke(new Object[] { obj }); // HrInit
            ready = true;
        } catch (Throwable t) {
            ready = false;
            obj = null;
        }
    }

    public static void indeterminate(Stage stage) {
        setState(stage, TPF_INDETERMINATE);
    }

    public static void progress(Stage stage, long completed, long total) {
        if (!ready || stage == null) {
            return;
        }
        HWND hwnd = find(stage);
        if (hwnd == null) {
            return;
        }
        try {
            slot(11).invoke(new Object[] { obj, hwnd.getPointer(), completed, total });
        } catch (Throwable t) {
            ready = false;
        }
    }

    public static void reset(Stage stage) {
        setState(stage, TPF_NOPROGRESS);
    }

    private static void setState(Stage stage, int flags) {
        if (!ready || stage == null) {
            return;
        }
        HWND hwnd = find(stage);
        if (hwnd == null) {
            return;
        }
        try {
            slot(12).invoke(new Object[] { obj, hwnd.getPointer(), flags });
        } catch (Throwable t) {
            ready = false;
        }
    }

    private static Function slot(int index) {
        Pointer vtable = obj.getPointer(0);
        return Function.getFunction(vtable.getPointer(index * Native.POINTER_SIZE), Function.C_CONVENTION);
    }

    private static HWND find(Stage stage) {
        try {
            return User32.INSTANCE.FindWindow(null, stage.getTitle());
        } catch (Throwable t) {
            return null;
        }
    }
}
