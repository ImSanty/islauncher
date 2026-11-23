import dev.voxelite.launcher.core.db.VdbCrypto;
import java.nio.file.*;
String table = "[{\"id\":1,\"json_data\":\"{\\\"n\\\":42,\\\"ok\\\":true}\"}]";
String enc = VdbCrypto.encrypt(table);
Files.writeString(Path.of("C:/Cosas/Dev/islauncher/tools/vdb-interop/java_out.vdb"), enc);
System.out.println("java encrypt ok: " + enc.substring(0, 40) + "... len=" + enc.length());
/exit
