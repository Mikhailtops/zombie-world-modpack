package dev.zombieworld.audit;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.net.URI;
import java.util.regex.Pattern;

record AuditDestination(URI uri, String chatId) {
    private static final Pattern DISCORD = Pattern.compile(
            "https://discord\\.com/api/webhooks/[0-9]{1,25}/[A-Za-z0-9_-]{15,250}");
    private static final Pattern TOKEN = Pattern.compile("[0-9]{1,25}:[A-Za-z0-9_-]{15,150}");
    private static final Pattern CHAT = Pattern.compile("-?[0-9]{1,20}|@[A-Za-z0-9_]{5,64}");

    static AuditDestination parse(String webhookOrToken, String chatId) {
        if (chatId == null && DISCORD.matcher(webhookOrToken).matches()) {
            return new AuditDestination(URI.create(webhookOrToken), null);
        }
        if (chatId != null && TOKEN.matcher(webhookOrToken).matches() && CHAT.matcher(chatId).matches()) {
            return new AuditDestination(URI.create("https://api.telegram.org/bot" + webhookOrToken + "/sendMessage"), chatId);
        }
        throw new IllegalArgumentException("Use a Discord webhook or a Telegram bot token followed by its chat ID.");
    }

    String platform() {
        return chatId == null ? "Discord" : "Telegram";
    }

    String payload(String message) {
        var json = new JsonObject();
        if (chatId == null) {
            json.addProperty("content", message);
            var allowedMentions = new JsonObject();
            allowedMentions.add("parse", new JsonArray());
            json.add("allowed_mentions", allowedMentions);
        } else {
            json.addProperty("chat_id", chatId);
            json.addProperty("text", message);
        }
        return json.toString();
    }

    @Override
    public String toString() {
        return platform();
    }
}
