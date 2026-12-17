package dev.redcoder.rewindsystem;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/** MiniMessage based messages loaded from messages.yml. */
public final class Messages {
    private final RewindSystemPlugin plugin;
    private final MiniMessage mm = MiniMessage.miniMessage();
    private YamlConfiguration yaml;

    public Messages(RewindSystemPlugin plugin) {
        this.plugin = plugin;
        reload();
    }

    public void reload() {
        yaml = YamlConfiguration.loadConfiguration(new File(plugin.getDataFolder(), "messages.yml"));
        try (InputStream in = plugin.getResource("messages.yml")) {
            if (in != null) {
                yaml.setDefaults(YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8)));
            }
        } catch (IOException ignored) {
            // defaults are optional
        }
    }

    public String raw(String key) {
        String v = yaml.getString(key);
        return v == null ? "<red>[missing message: " + key + "]" : v;
    }

    public Component get(String key, TagResolver... extra) {
        TagResolver.Builder b = TagResolver.builder();
        String prefix = yaml.getString("prefix");
        b.resolver(Placeholder.parsed("prefix", prefix == null ? "" : prefix));
        b.resolvers(extra);
        return mm.deserialize(raw(key), b.build());
    }

    public void send(CommandSender to, String key, TagResolver... extra) {
        to.sendMessage(get(key, extra));
    }

    /** Parsed placeholder (value may contain MiniMessage markup, use for numbers/ids). */
    public static TagResolver p(String key, Object value) {
        return Placeholder.parsed(key, String.valueOf(value));
    }

    /** Unparsed placeholder (user supplied text, shown literally). */
    public static TagResolver u(String key, String value) {
        return Placeholder.unparsed(key, value == null ? "" : value);
    }
}
