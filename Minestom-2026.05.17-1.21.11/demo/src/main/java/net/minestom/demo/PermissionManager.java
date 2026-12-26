package net.minestom.demo;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.CommandSender;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.arguments.ArgumentType;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.entity.Player;
import net.minestom.server.event.GlobalEventHandler;
import net.minestom.server.event.player.PlayerChatEvent;
import net.minestom.server.event.player.PlayerSpawnEvent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public final class PermissionManager {

    private static final String DEFAULT_GROUP = "default";
    private static final String ADMIN_GROUP = "admin";

    private static final List<String> KNOWN_PERMISSIONS = List.of(
            "*",
            "server.gamemode",
            "server.gamemode.f3f4",
            "server.setspawn",
            "server.spawn",
            "server.setwarp",
            "server.delwarp",
            "server.warps",
            "server.warp",
            "server.warp.instant",
            "server.npc.admin",
            "server.holo.admin",
            "server.save.admin",
            "server.mobarena.admin"
    );

    public static final class GroupData {
        private String prefix;
        private String parent;
        private final Map<String, Boolean> permissions = new ConcurrentHashMap<>();

        public GroupData(String prefix, String parent) {
            this.prefix = prefix != null ? prefix : "";
            this.parent = (parent != null && !parent.isBlank()) ? parent.toLowerCase(Locale.ROOT) : null;
        }

        public String getPrefix() {
            return prefix;
        }

        public void setPrefix(String prefix) {
            this.prefix = prefix != null ? prefix : "";
        }

        public String getParent() {
            return parent;
        }

        public void setParent(String parent) {
            this.parent = (parent != null && !parent.isBlank()) ? parent.toLowerCase(Locale.ROOT) : null;
        }

        public Map<String, Boolean> getPermissions() {
            return permissions;
        }
    }

    private final Path dataFile;
    private final Map<String, GroupData> groups = new ConcurrentHashMap<>();
    private final Map<UUID, String> userGroups = new ConcurrentHashMap<>();
    private final Map<UUID, Map<String, Boolean>> userPermissions = new ConcurrentHashMap<>();

    public PermissionManager(Path dataFile) {
        this.dataFile = dataFile;
        initDefaultGroups();
        load();
        ensureDefaultGroupsExist();
        save();
    }

    private void initDefaultGroups() {
        GroupData def = new GroupData("", null);
        def.getPermissions().put("server.spawn", true);
        def.getPermissions().put("server.warps", true);
        def.getPermissions().put("server.warp", true);

        GroupData admin = new GroupData("&#FC3030&lAdmin", DEFAULT_GROUP);
        admin.getPermissions().put("*", true);
        admin.getPermissions().put("server.gamemode", true);
        admin.getPermissions().put("server.gamemode.f3f4", true);
        admin.getPermissions().put("server.mobarena.admin", true);

        groups.put(DEFAULT_GROUP, def);
        groups.put(ADMIN_GROUP, admin);
    }

    private void ensureDefaultGroupsExist() {
        groups.putIfAbsent(DEFAULT_GROUP, new GroupData("", null));
        groups.putIfAbsent(ADMIN_GROUP, new GroupData("&#FC3030&lAdmin", DEFAULT_GROUP));
    }

    public String getUserGroup(UUID uuid) {
        if (uuid == null) return DEFAULT_GROUP;
        String g = userGroups.get(uuid);
        if (g == null || !groups.containsKey(g)) {
            return DEFAULT_GROUP;
        }
        return g;
    }

    public void setUserGroup(UUID uuid, String groupName) {
        if (uuid == null || groupName == null) return;
        String key = groupName.toLowerCase(Locale.ROOT);
        groups.putIfAbsent(key, new GroupData("", DEFAULT_GROUP));
        userGroups.put(uuid, key);
        save();
    }

    public String getPrefix(UUID uuid) {
        String groupName = getUserGroup(uuid);
        GroupData group = groups.get(groupName);
        if (group == null) return "";
        if (!group.getPrefix().isEmpty()) {
            return group.getPrefix();
        }
        if (group.getParent() != null) {
            GroupData parent = groups.get(group.getParent());
            if (parent != null) {
                return parent.getPrefix();
            }
        }
        return "";
    }

    public boolean hasPermission(CommandSender sender, String permission) {
        if (sender == null || permission == null || permission.isBlank()) {
            return false;
        }
        if (!(sender instanceof Player player)) {
            return true;
        }
        return hasPermission(player.getUuid(), permission);
    }

    public boolean hasPermission(UUID uuid, String permission) {
        if (uuid == null || permission == null || permission.isBlank()) {
            return false;
        }
        String perm = permission.toLowerCase(Locale.ROOT);

        Map<String, Boolean> uPerms = userPermissions.get(uuid);
        if (uPerms != null) {
            if (uPerms.containsKey(perm)) {
                return Boolean.TRUE.equals(uPerms.get(perm));
            }
            if (uPerms.containsKey("*")) {
                return Boolean.TRUE.equals(uPerms.get("*"));
            }
        }

        String groupName = getUserGroup(uuid);
        return resolveGroupPermission(groupName, perm, new HashSet<>());
    }

    private boolean resolveGroupPermission(String groupName, String perm, Set<String> visited) {
        if (groupName == null || !visited.add(groupName)) {
            return false;
        }
        GroupData group = groups.get(groupName);
        if (group == null) {
            return false;
        }
        Map<String, Boolean> gPerms = group.getPermissions();
        if (gPerms.containsKey(perm)) {
            return Boolean.TRUE.equals(gPerms.get(perm));
        }
        if (gPerms.containsKey("*")) {
            return Boolean.TRUE.equals(gPerms.get("*"));
        }
        if (group.getParent() != null) {
            return resolveGroupPermission(group.getParent(), perm, visited);
        }
        return false;
    }

    public void syncPermissionLevel(Player player) {
        if (player == null) return;
        UUID uuid = player.getUuid();
        boolean canUseF3F4 = hasPermission(uuid, "*")
                || hasPermission(uuid, "server.gamemode.f3f4")
                || hasPermission(uuid, "server.gamemode");
        player.setPermissionLevel(canUseF3F4 ? 2 : 0);
    }

    public void refreshAllPermissionLevels() {
        for (Player online : MinecraftServer.getConnectionManager().getOnlinePlayers()) {
            syncPermissionLevel(online);
        }
    }

    public void updateTabListName(Player player) {
        if (player == null) return;
        Component tabName = buildPrefixWithSpace(player.getUuid())
                .append(Component.text(player.getUsername(), NamedTextColor.GRAY));
        player.setDisplayName(tabName);
    }

    public void refreshAllTabNames() {
        for (Player online : MinecraftServer.getConnectionManager().getOnlinePlayers()) {
            updateTabListName(online);
        }
    }

    public void registerListeners(GlobalEventHandler events) {
        events.addListener(PlayerSpawnEvent.class, event -> {
            Player player = event.getPlayer();
            syncPermissionLevel(player);
            updateTabListName(player);
        });

        events.addListener(PlayerChatEvent.class, event -> {
            Player player = event.getPlayer();
            Component prefixComp = buildPrefixWithSpace(player.getUuid());
            Component msgComp = Component.text(event.getRawMessage(), NamedTextColor.WHITE);

            Component formatted = prefixComp
                    .append(Component.text(player.getUsername(), NamedTextColor.GRAY))
                    .append(Component.text(": ", NamedTextColor.DARK_GRAY))
                    .append(msgComp);

            event.setFormattedMessage(formatted);
        });
    }

    private Component buildPrefixWithSpace(UUID uuid) {
        String rawPrefix = getPrefix(uuid);
        if (rawPrefix == null || rawPrefix.isBlank() || "none".equalsIgnoreCase(rawPrefix.trim())) {
            return Component.empty();
        }
        String normalized = rawPrefix.endsWith(" ") ? rawPrefix : rawPrefix + " ";
        return formatColorCodes(normalized);
    }

    public void registerCommand() {
        var targetArg = ArgumentType.String("target").setSuggestionCallback((sender, ctx, suggestion) -> {
            suggestion.addEntry(new SuggestionEntry("user"));
            suggestion.addEntry(new SuggestionEntry("group"));
        });

        var nameArg = ArgumentType.String("name").setSuggestionCallback((sender, ctx, suggestion) -> {
            String target = ctx.getRaw("target");
            if ("group".equalsIgnoreCase(target)) {
                for (String g : groups.keySet()) {
                    suggestion.addEntry(new SuggestionEntry(g));
                }
            } else if ("user".equalsIgnoreCase(target)) {
                for (Player p : MinecraftServer.getConnectionManager().getOnlinePlayers()) {
                    suggestion.addEntry(new SuggestionEntry(p.getUsername()));
                }
            }
        });

        var actionArg = ArgumentType.String("action").setSuggestionCallback((sender, ctx, suggestion) -> {
            String target = ctx.getRaw("target");
            if ("group".equalsIgnoreCase(target)) {
                suggestion.addEntry(new SuggestionEntry("create"));
                suggestion.addEntry(new SuggestionEntry("prefix"));
                suggestion.addEntry(new SuggestionEntry("parent"));
                suggestion.addEntry(new SuggestionEntry("perm"));
            } else if ("user".equalsIgnoreCase(target)) {
                suggestion.addEntry(new SuggestionEntry("group"));
                suggestion.addEntry(new SuggestionEntry("perm"));
                suggestion.addEntry(new SuggestionEntry("info"));
            }
        });

        var valueArg = ArgumentType.String("value").setSuggestionCallback((sender, ctx, suggestion) -> {
            String action = ctx.getRaw("action");
            if ("group".equalsIgnoreCase(ctx.getRaw("target")) && "group".equalsIgnoreCase(action)) {
                for (String g : groups.keySet()) {
                    suggestion.addEntry(new SuggestionEntry(g));
                }
            } else if ("parent".equalsIgnoreCase(action)) {
                suggestion.addEntry(new SuggestionEntry("none"));
                for (String g : groups.keySet()) {
                    suggestion.addEntry(new SuggestionEntry(g));
                }
            } else if ("perm".equalsIgnoreCase(action)) {
                for (String perm : KNOWN_PERMISSIONS) {
                    suggestion.addEntry(new SuggestionEntry(perm));
                }
            } else if ("prefix".equalsIgnoreCase(action)) {
                suggestion.addEntry(new SuggestionEntry("none"));
            }
        });

        var extraArg = ArgumentType.String("extra").setSuggestionCallback((sender, ctx, suggestion) -> {
            if ("perm".equalsIgnoreCase(ctx.getRaw("action"))) {
                suggestion.addEntry(new SuggestionEntry("true"));
                suggestion.addEntry(new SuggestionEntry("false"));
            }
        });

        Command lpCmd = new Command("lp", "luckperms", "perms");
        lpCmd.setDefaultExecutor((sender, ctx) -> {
            if (!checkAdmin(sender)) return;
            sender.sendMessage(Component.text("=== PERMISSIONS (/lp) ===", NamedTextColor.GOLD, TextDecoration.BOLD));
            sender.sendMessage(Component.text("/lp group create <grupa>", NamedTextColor.YELLOW));
            sender.sendMessage(Component.text("/lp group prefix <grupa> <prefix|none>", NamedTextColor.YELLOW));
            sender.sendMessage(Component.text("/lp group parent <grupa> <rodzic|none>", NamedTextColor.YELLOW));
            sender.sendMessage(Component.text("/lp group perm <grupa> <permisja> <true|false>", NamedTextColor.YELLOW));
            sender.sendMessage(Component.text("/lp user group <gracz> <grupa>", NamedTextColor.AQUA));
            sender.sendMessage(Component.text("/lp user perm <gracz> <permisja> <true|false>", NamedTextColor.AQUA));
            sender.sendMessage(Component.text("/lp user info <gracz>", NamedTextColor.AQUA));
        });

        // 3 argumenty: /lp group create <grupa> | /lp user info <gracz>
        lpCmd.addSyntax((sender, ctx) -> {
            if (!checkAdmin(sender)) return;
            String target = ctx.get(targetArg).toLowerCase(Locale.ROOT);
            String name = ctx.get(nameArg).toLowerCase(Locale.ROOT);
            String action = ctx.get(actionArg).toLowerCase(Locale.ROOT);

            if ("group".equals(target) && "create".equals(action)) {
                groups.putIfAbsent(name, new GroupData("", DEFAULT_GROUP));
                save();
                sender.sendMessage(Component.text("Utworzono grupę: ", NamedTextColor.GREEN)
                        .append(Component.text(name, NamedTextColor.GOLD)));
            } else if ("user".equals(target) && "info".equals(action)) {
                UUID uuid = resolvePlayerUuid(name);
                if (uuid == null) {
                    sender.sendMessage(Component.text("Nie znaleziono gracza: " + name, NamedTextColor.RED));
                    return;
                }
                String groupName = getUserGroup(uuid);
                sender.sendMessage(Component.text("Gracz: ", NamedTextColor.GRAY)
                        .append(Component.text(name, NamedTextColor.WHITE))
                        .append(Component.text(" | Grupa: ", NamedTextColor.GRAY))
                        .append(Component.text(groupName, NamedTextColor.GOLD)));
            } else {
                sender.sendMessage(Component.text("Niepoprawna składnia /lp.", NamedTextColor.RED));
            }
        }, targetArg, nameArg, actionArg);

        // 4 argumenty: /lp group prefix <grupa> <prefix> | /lp group parent <grupa> <parent> | /lp user group <gracz> <grupa>
        lpCmd.addSyntax((sender, ctx) -> {
            if (!checkAdmin(sender)) return;
            String target = ctx.get(targetArg).toLowerCase(Locale.ROOT);
            String name = ctx.get(nameArg).toLowerCase(Locale.ROOT);
            String action = ctx.get(actionArg).toLowerCase(Locale.ROOT);
            String value = ctx.get(valueArg);

            if ("group".equals(target)) {
                GroupData group = groups.computeIfAbsent(name, k -> new GroupData("", DEFAULT_GROUP));
                if ("prefix".equals(action)) {
                    String newPrefix = "none".equalsIgnoreCase(value) ? "" : value;
                    group.setPrefix(newPrefix);
                    save();
                    refreshAllTabNames();
                    sender.sendMessage(Component.text("Ustawiono prefix dla grupy " + name + ": ", NamedTextColor.GREEN)
                            .append(formatColorCodes(newPrefix)));
                } else if ("parent".equals(action)) {
                    String parent = "none".equalsIgnoreCase(value) ? null : value.toLowerCase(Locale.ROOT);
                    if (parent != null) {
                        groups.putIfAbsent(parent, new GroupData("", null));
                    }
                    group.setParent(parent);
                    save();
                    refreshAllTabNames();
                    refreshAllPermissionLevels();
                    sender.sendMessage(Component.text("Ustawiono rodzica dla grupy " + name + ": " + (parent != null ? parent : "brak"), NamedTextColor.GREEN));
                } else {
                    sender.sendMessage(Component.text("Nieznana akcja dla grupy.", NamedTextColor.RED));
                }
            } else if ("user".equals(target) && "group".equals(action)) {
                UUID uuid = resolvePlayerUuid(name);
                if (uuid == null) {
                    sender.sendMessage(Component.text("Nie znaleziono gracza: " + name, NamedTextColor.RED));
                    return;
                }
                String newGroup = value.toLowerCase(Locale.ROOT);
                setUserGroup(uuid, newGroup);
                refreshAllTabNames();
                refreshAllPermissionLevels();
                sender.sendMessage(Component.text("Ustawiono grupę " + newGroup + " dla gracza " + name + ".", NamedTextColor.GREEN));
            } else {
                sender.sendMessage(Component.text("Niepoprawna składnia /lp.", NamedTextColor.RED));
            }
        }, targetArg, nameArg, actionArg, valueArg);

        // 5 argumentów: /lp group perm <grupa> <permisja> <true|false> | /lp user perm <gracz> <permisja> <true|false>
        lpCmd.addSyntax((sender, ctx) -> {
            if (!checkAdmin(sender)) return;
            String target = ctx.get(targetArg).toLowerCase(Locale.ROOT);
            String name = ctx.get(nameArg).toLowerCase(Locale.ROOT);
            String action = ctx.get(actionArg).toLowerCase(Locale.ROOT);
            String perm = ctx.get(valueArg).toLowerCase(Locale.ROOT);
            boolean enabled = Boolean.parseBoolean(ctx.get(extraArg));

            if (!"perm".equals(action)) {
                sender.sendMessage(Component.text("Niepoprawna akcja /lp.", NamedTextColor.RED));
                return;
            }

            if ("group".equals(target)) {
                GroupData group = groups.computeIfAbsent(name, k -> new GroupData("", DEFAULT_GROUP));
                group.getPermissions().put(perm, enabled);
                save();
                refreshAllPermissionLevels();
                sender.sendMessage(Component.text("Grupa " + name + " -> " + perm + " = " + enabled, NamedTextColor.GREEN));
            } else if ("user".equals(target)) {
                UUID uuid = resolvePlayerUuid(name);
                if (uuid == null) {
                    sender.sendMessage(Component.text("Nie znaleziono gracza: " + name, NamedTextColor.RED));
                    return;
                }
                userPermissions.computeIfAbsent(uuid, k -> new ConcurrentHashMap<>()).put(perm, enabled);
                save();
                refreshAllPermissionLevels();
                sender.sendMessage(Component.text("Gracz " + name + " -> " + perm + " = " + enabled, NamedTextColor.GREEN));
            }
        }, targetArg, nameArg, actionArg, valueArg, extraArg);

        MinecraftServer.getCommandManager().register(lpCmd);
    }

    private boolean checkAdmin(CommandSender sender) {
        if (!(sender instanceof Player)) {
            return true;
        }
        if (hasPermission(sender, "*") || hasPermission(sender, "server.lp.admin")) {
            return true;
        }
        sender.sendMessage(Component.text("Brak uprawnień do komendy /lp!", NamedTextColor.RED));
        return false;
    }

    private UUID resolvePlayerUuid(String username) {
        for (Player online : MinecraftServer.getConnectionManager().getOnlinePlayers()) {
            if (online.getUsername().equalsIgnoreCase(username)) {
                return online.getUuid();
            }
        }
        return UUID.nameUUIDFromBytes(("OfflinePlayer:" + username).getBytes(StandardCharsets.UTF_8));
    }

    private Component formatColorCodes(String raw) {
        if (raw == null || raw.isEmpty()) {
            return Component.empty();
        }
        Component result = Component.empty();
        TextColor currentColor = NamedTextColor.GRAY;
        boolean bold = false;
        boolean italic = false;

        StringBuilder buffer = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if ((c == '&' || c == '§') && i + 1 < raw.length()) {
                // Obsługa hex RGB: &#RRGGBB
                if (raw.charAt(i + 1) == '#' && i + 7 < raw.length()) {
                    String hex = raw.substring(i + 2, i + 8);
                    TextColor parsedHex = TextColor.fromHexString("#" + hex);
                    if (parsedHex != null) {
                        if (buffer.length() > 0) {
                            result = result.append(buildPart(buffer, currentColor, bold, italic));
                        }
                        currentColor = parsedHex;
                        bold = false;
                        italic = false;
                        i += 7;
                        continue;
                    }
                }

                // Klasyczne kody &0-&f, &l, &o, &r
                char code = Character.toLowerCase(raw.charAt(i + 1));
                boolean handled = false;
                if (code == 'l') {
                    if (buffer.length() > 0) {
                        result = result.append(buildPart(buffer, currentColor, bold, italic));
                    }
                    bold = true;
                    handled = true;
                } else if (code == 'o') {
                    if (buffer.length() > 0) {
                        result = result.append(buildPart(buffer, currentColor, bold, italic));
                    }
                    italic = true;
                    handled = true;
                } else if (code == 'r') {
                    if (buffer.length() > 0) {
                        result = result.append(buildPart(buffer, currentColor, bold, italic));
                    }
                    bold = false;
                    italic = false;
                    currentColor = NamedTextColor.GRAY;
                    handled = true;
                } else {
                    TextColor mapped = mapLegacyColor(code);
                    if (mapped != null) {
                        if (buffer.length() > 0) {
                            result = result.append(buildPart(buffer, currentColor, bold, italic));
                        }
                        currentColor = mapped;
                        bold = false;
                        italic = false;
                        handled = true;
                    }
                }

                if (handled) {
                    i++;
                    continue;
                }
            }
            buffer.append(c);
        }

        if (buffer.length() > 0) {
            result = result.append(buildPart(buffer, currentColor, bold, italic));
        }
        return result;
    }

    private Component buildPart(StringBuilder buffer, TextColor color, boolean bold, boolean italic) {
        Component part = Component.text(buffer.toString(), color);
        if (bold) part = part.decorate(TextDecoration.BOLD);
        if (italic) part = part.decorate(TextDecoration.ITALIC);
        buffer.setLength(0);
        return part;
    }

    private TextColor mapLegacyColor(char code) {
        return switch (code) {
            case '0' -> NamedTextColor.BLACK;
            case '1' -> NamedTextColor.DARK_BLUE;
            case '2' -> NamedTextColor.DARK_GREEN;
            case '3' -> NamedTextColor.DARK_AQUA;
            case '4' -> NamedTextColor.DARK_RED;
            case '5' -> NamedTextColor.DARK_PURPLE;
            case '6' -> NamedTextColor.GOLD;
            case '7' -> NamedTextColor.GRAY;
            case '8' -> NamedTextColor.DARK_GRAY;
            case '9' -> NamedTextColor.BLUE;
            case 'a' -> NamedTextColor.GREEN;
            case 'b' -> NamedTextColor.AQUA;
            case 'c' -> NamedTextColor.RED;
            case 'd' -> NamedTextColor.LIGHT_PURPLE;
            case 'e' -> NamedTextColor.YELLOW;
            case 'f' -> NamedTextColor.WHITE;
            default -> null;
        };
    }

    private void save() {
        try {
            if (dataFile.getParent() != null) {
                Files.createDirectories(dataFile.getParent());
            }
            List<String> lines = new ArrayList<>();
            for (var entry : groups.entrySet()) {
                String gName = entry.getKey();
                GroupData g = entry.getValue();
                String parentStr = g.getParent() != null ? g.getParent() : "";
                lines.add("GROUP;" + gName + ";" + parentStr + ";" + g.getPrefix());
                for (var pEntry : g.getPermissions().entrySet()) {
                    lines.add("GPERM;" + gName + ";" + pEntry.getKey() + ";" + pEntry.getValue());
                }
            }
            for (var entry : userGroups.entrySet()) {
                lines.add("USERGROUP;" + entry.getKey() + ";" + entry.getValue());
            }
            for (var entry : userPermissions.entrySet()) {
                UUID uuid = entry.getKey();
                for (var pEntry : entry.getValue().entrySet()) {
                    lines.add("UPERM;" + uuid + ";" + pEntry.getKey() + ";" + pEntry.getValue());
                }
            }
            Files.write(dataFile, lines, StandardCharsets.UTF_8);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private void load() {
        if (!Files.exists(dataFile)) return;
        try {
            for (String line : Files.readAllLines(dataFile, StandardCharsets.UTF_8)) {
                if (line.isBlank()) continue;
                String[] p = line.split(";", 4);
                switch (p[0]) {
                    case "GROUP" -> {
                        if (p.length >= 4) {
                            String gName = p[1].toLowerCase(Locale.ROOT);
                            String parent = p[2].isBlank() ? null : p[2].toLowerCase(Locale.ROOT);
                            groups.put(gName, new GroupData(p[3], parent));
                        }
                    }
                    case "GPERM" -> {
                        if (p.length >= 4) {
                            String gName = p[1].toLowerCase(Locale.ROOT);
                            groups.computeIfAbsent(gName, k -> new GroupData("", DEFAULT_GROUP))
                                    .getPermissions()
                                    .put(p[2].toLowerCase(Locale.ROOT), Boolean.parseBoolean(p[3]));
                        }
                    }
                    case "USERGROUP" -> {
                        if (p.length >= 3) {
                            userGroups.put(UUID.fromString(p[1]), p[2].toLowerCase(Locale.ROOT));
                        }
                    }
                    case "UPERM" -> {
                        if (p.length >= 4) {
                            userPermissions.computeIfAbsent(UUID.fromString(p[1]), k -> new ConcurrentHashMap<>())
                                    .put(p[2].toLowerCase(Locale.ROOT), Boolean.parseBoolean(p[3]));
                        }
                    }
                    default -> {
                    }
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }
}