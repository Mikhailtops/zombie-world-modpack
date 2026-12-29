package dev.zombieworld.audit;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import net.minecraftforge.fml.loading.FMLPaths;

final class AuditConfig {
    private static final String FILE_NAME = "zombieworld-audit.json";

    private AuditConfig() {}

    static AuditDestination load() throws IOException {
        Path file = FMLPaths.CONFIGDIR.get().resolve(FILE_NAME);
        if (!Files.exists(file)) {
            return null;
        }
        if (Files.size(file) > 4096) {
            throw new IOException("The audit configuration exceeds 4096 bytes.");
        }
        try (var reader = Files.newBufferedReader(file)) {
            var json = JsonParser.parseReader(reader).getAsJsonObject();
            String address = json.get("webhookOrToken").getAsString();
            String chatId = json.has("chatId") ? json.get("chatId").getAsString() : null;
            return AuditDestination.parse(address, chatId);
        }
    }

    static void save(String webhookOrToken, String chatId) throws IOException {
        Path directory = FMLPaths.CONFIGDIR.get();
        Files.createDirectories(directory);
        Path target = directory.resolve(FILE_NAME);
        Path temporary = Files.createTempFile(directory, ".zombieworld-audit-", ".tmp");
        try {
            var json = new JsonObject();
            json.addProperty("webhookOrToken", webhookOrToken);
            if (chatId != null) {
                json.addProperty("chatId", chatId);
            }
            try (var writer = Files.newBufferedWriter(temporary)) {
                new GsonBuilder().setPrettyPrinting().create().toJson(json, writer);
            }
            try {
                Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
