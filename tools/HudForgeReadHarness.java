import java.nio.file.Path;
import java.util.List;
import cpw.mods.jarhandling.SecureJar;
import net.minecraftforge.fml.loading.*;
import net.minecraftforge.fml.loading.moddiscovery.*;
import com.immortaladdon.orderguard.debuff.HudAdapterPlugin;

/** Actual Forge file lookup without launching Minecraft or loading core gameplay classes. */
public final class HudForgeReadHarness {
    public static void main(String[] args)throws Exception {
        var version=FMLLoader.class.getDeclaredField("versionInfo");version.setAccessible(true);
        version.set(null,new VersionInfo("47.4.23","1.20.1","20230612.114412","net.minecraftforge"));
        var core=new ModFile(SecureJar.from(Path.of(args[0])),null,ModFileParser::modsTomlParser);
        var addon=new ModFile(SecureJar.from(Path.of(args[1])),null,ModFileParser::modsTomlParser);
        LoadingModList.of(List.of(core,addon),List.of(),null);
        new HudAdapterPlugin().onLoad("com.immortaladdon.orderguard.mixin.hud");
        System.out.println("HUD_FORGE_READ_PASS java="+System.getProperty("java.version"));
    }
}
