package uk.iwaservice.classloadout.loadout;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.SnbtPrinterTagVisitor;
import net.minecraft.nbt.TagParser;
import net.minecraft.server.MinecraftServer;
import net.neoforged.fml.loading.FMLPaths;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** The SNBT files of {@code /class export|import} in {@code <game dir>/classloadout/}. */
public final class ConfigFiles {

    public static final String BACKUP = "backup-before-import";
    private static final String EXT = ".snbt";
    /** No separators or dots, so a name can never leave the folder. */
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    public static boolean isValidName(String name) {
        return NAME.matcher(name).matches();
    }

    private static Path dir() {
        return FMLPaths.GAMEDIR.get().resolve("classloadout");
    }

    private static Path file(String name) {
        return dir().resolve(name + EXT);
    }

    public static List<String> list() {
        try (Stream<Path> files = Files.list(dir())) {
            return files.map(p -> p.getFileName().toString())
                    .filter(f -> f.endsWith(EXT))
                    .map(f -> f.substring(0, f.length() - EXT.length()))
                    .filter(ConfigFiles::isValidName)
                    .sorted()
                    .toList();
        } catch (IOException e) {
            return List.of();
        }
    }

    /** True if an existing file was overwritten. */
    public static boolean export(MinecraftServer server, LoadoutManager manager, String name) throws IOException {
        Files.createDirectories(dir());
        boolean existed = Files.exists(file(name));
        Files.writeString(file(name), new SnbtPrinterTagVisitor().visit(manager.exportConfig(server.registryAccess())), StandardCharsets.UTF_8);
        return existed;
    }

    /**
     * Imports {@code name}, after backing the current settings up to {@link #BACKUP}. Nothing changes
     * unless the file is fully valid and the backup was written; the exception message says why not.
     */
    public static void importFile(MinecraftServer server, String name) throws Exception {
        LoadoutManager current = LoadoutManager.get(server);
        CompoundTag tag;
        try {
            // Read before the backup is written, so importing the backup file itself works.
            tag = TagParser.parseTag(Files.readString(file(name), StandardCharsets.UTF_8));
        } catch (NoSuchFileException e) {
            throw new IOException("no such file");
        } catch (CommandSyntaxException e) {
            throw new IOException("not valid SNBT: " + e.getMessage());
        }
        LoadoutManager replacement = current.withConfig(tag, server.registryAccess());
        try {
            export(server, current, BACKUP);
        } catch (IOException e) {
            throw new IOException("could not write the backup: " + e);
        }
        current.replaceWith(server, replacement);
    }

    private ConfigFiles() {}
}
