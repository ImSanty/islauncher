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
 * `CoCreateInstance` y llamado por vtable (X2: slots reales — HrInit=3,
 * SetProgressValue=9, SetProgressState=10; 11/12 son RegisterTab/
 * UnregisterTab). Windows-only; cualquier fallo degrada a no-op.
 * `FindWindowW` por el título del stage ('VoxeliteLauncher').
 */
public final class TaskbarProgress {

    // X2: GUIDs reales del SDK (antes eran inventados → CoCreateInstance
    // fallaba, obj null, ready=false y toda la feature era no-op silencioso)
    private static final String CLSID_TASKBAR_LIST = "{56FDF344-FD6D-11d0-958A-006097C9A090}";
    private static final String IID_TASKBAR_LIST3 = "{EA1AFB91-9E28-4B86-90E9-9E9F8A5EEFAF}";
    // X2: flags TBPF_* reales — el viejo TPF_INDETERMINATE=4 era en realidad
    // TBPF_ERROR; indeterminado es 0x1
    private static final int TBPF_NOPROGRESS = 0x0;
    private static final int TBPF_INDETERMINATE = 0x1;
    private static final int TBPF_ERROR = 0x4;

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
            // X2: el comentario decía MTA pero 2 = COINIT_APARTMENTTHREADED;
            // STA sí es lo correcto para ITaskbarList3 (se queda el 2)
            Ole32.INSTANCE.CoInitializeEx(null, 2); // COINIT_APARTMENTTHREADED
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
        setState(stage, TBPF_INDETERMINATE);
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
            slot(9).invoke(new Object[] { obj, hwnd.getPointer(), completed, total }); // X2: SetProgressValue
        } catch (Throwable t) {
            ready = false;
        }
    }

    public static void reset(Stage stage) {
        setState(stage, TBPF_NOPROGRESS);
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
            slot(10).invoke(new Object[] { obj, hwnd.getPointer(), flags }); // X2: SetProgressState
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
