import dev.voxelite.launcher.core.db.VdbCrypto;
import java.nio.file.*;
String fromNode = Files.readString(Path.of("C:/Cosas/Dev/islauncher/tools/vdb-interop/node_out.vdb"));
String plain = VdbCrypto.decrypt(fromNode);
System.out.println("java lee .vdb de Node → " + plain);
System.out.println("decrypt invalido → " + VdbCrypto.decrypt("zzz:zzz"));
/exit
