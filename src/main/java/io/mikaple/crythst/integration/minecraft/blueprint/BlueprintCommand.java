package io.mikaple.crythst.integration.minecraft.blueprint;

import net.minecraft.server.permissions.PermissionCheck;
import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.arguments.StringArgument;
import com.mojang.brigadier.context.CommandContext;
import io.mikaple.crythst.api.blueprint.Blueprint;
import io.mikaple.crythst.api.blueprint.BlueprintReader;
import io.mikaple.crythst.api.world.WorldEditOptions;
import io.mikaple.crythst.api.world.WorldEditResult;
import io.mikaple.crythst.integration.minecraft.CommandSuggestions;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.suggestions.SuggestionContext;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.permissions.Permissions;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/**
 * Administrative blueprint reader and paster.
 *
 * <p>Reading is content-based through {@link BlueprintReader}; pasting builds a
 * world-runtime batch through {@link BlueprintPaster}, so an optional native
 * block-update backend is always honoured. This command never calls
 * {@code ServerLevel#setBlock} itself.</p>
 */
public final class BlueprintCommand {
    private static final int SUGGESTION_LIMIT = 100;

    private BlueprintCommand() {
    }

    /** Registers {@code /blueprint} and its {@code /schem} alias. */
    public static void register(CommandDispatcher<CommandSourceStack> dispatcher,
                                CommandBuildContext buildContext,
                                Commands.CommandSelection selection) {
        final var root = dispatcher.register(Commands.literal("blueprint")
                .requires(Commands.hasPermission(new PermissionCheck.Require(Permissions.COMMANDS_GAMEMASTER)))
                .then(Commands.literal("list").executes(BlueprintCommand::listFiles))
                .then(Commands.literal("read")
                        .then(Commands.argument("file", StringArgument.string())
                                .suggests(CommandSuggestions.serverOnly(BlueprintCommand::suggestFiles))
                                .executes(BlueprintCommand::readInfo)))
                .then(Commands.literal("paste")
                        .then(Commands.argument("file", StringArgument.string())
                                .suggests(CommandSuggestions.serverOnly(BlueprintCommand::suggestFiles))
                                .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                        .executes(ctx -> paste(ctx, null))
                                        .then(Commands.argument("options", StringArgument.word())
                                                .suggests(CommandSuggestions.serverOnly(
                                                        (server, source, builder) ->
                                                                SuggestionContext.suggest(
                                                                        optionSuggestions(), builder)))
                                                .executes(ctx -> paste(ctx,
                                                        StringArgument.getString(ctx, "options"))))))));
        // Crythst Creative registers its own `/schem` command tree on top of
        // the library. Registering a second `/schem` redirect here would lose
        // its children during Brigadier merging and leave aliases pointing at
        // an unattached node (rejected by 26.4.1's suggestion tree). When
        // Creative is present it owns `/schem`; standalone Crythst keeps the
        // alias.
        if (!creativeBlueprintCommandsPresent()) {
            dispatcher.register(Commands.literal("schem")
                    .requires(Commands.hasPermission(new PermissionCheck.Require(Permissions.COMMANDS_GAMEMASTER)))
                    .redirect(root));
        }
    }

    private static boolean creativeBlueprintCommandsPresent() {
        try {
            Class.forName("io.mikaple.crythst.creative.blueprint.BlueprintCommands",
                    false, BlueprintCommand.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException | LinkageError ignored) {
            return false;
        }
    }

    private static int listFiles(CommandContext<CommandSourceStack> context) {
        final CommandSourceStack source = context.getSource();
        final List<String> files = new ArrayList<>();
        for (Path root : roots(source.getServer())) {
            if (!Files.isDirectory(root)) {
                continue;
            }
            try (Stream<Path> stream = Files.list(root)) {
                stream.filter(Files::isRegularFile)
                        .filter(BlueprintCommand::looksLikeBlueprint)
                        .sorted()
                        .limit(SUGGESTION_LIMIT)
                        .forEach(path -> files.add(root.relativize(path).toString()));
            } catch (IOException ignored) {
                // A missing or unreadable optional directory is not an error.
            }
        }
        if (files.isEmpty()) {
            source.sendSuccess(() -> Component.literal(
                    "Blueprint: no supported files under schematics/ or blueprints/"), false);
            return 0;
        }
        source.sendSuccess(() -> Component.literal(
                "Blueprint files (" + files.size() + "): " + String.join(", ", files)), false);
        return files.size();
    }

    private static int readInfo(CommandContext<CommandSourceStack> context) {
        final CommandSourceStack source = context.getSource();
        try {
            final Blueprint blueprint = read(source, StringArgument.getString(context, "file"));
            source.sendSuccess(() -> Component.literal(describe(blueprint)), false);
            for (String warning : blueprint.warnings()) {
                source.sendSuccess(() -> Component.literal("  warning: " + warning), false);
            }
            return blueprint.isEmpty() ? 0 : 1;
        } catch (IOException | RuntimeException error) {
            source.sendFailure(Component.literal("Blueprint read failed: " + error.getMessage()));
            return 0;
        }
    }

    private static int paste(CommandContext<CommandSourceStack> context,
                             String optionToken) {
        final CommandSourceStack source = context.getSource();
        try {
            final WorldEditOptions options = parseOptions(optionToken);
            final Blueprint blueprint = read(source, StringArgument.getString(context, "file"));
            final BlockPos target = BlockPosArgument.getBlockPos(context, "pos");
            final WorldEditResult result = BlueprintPaster.paste(
                    blueprint, source.getLevel(), target, options);
            source.sendSuccess(() -> Component.literal(
                    "Pasted " + blueprint.name() + " at " + target.toShortString()
                            + " | " + result.summary()), true);
            return result.failed() == 0 ? 1 : 0;
        } catch (IOException | RuntimeException error) {
            source.sendFailure(Component.literal("Blueprint paste failed: " + error.getMessage()));
            return 0;
        }
    }

    private static Blueprint read(CommandSourceStack source, String rawFile) throws IOException {
        return BlueprintReader.read(resolve(source.getServer(), rawFile),
                source.getServer().registryAccess());
    }

    private static Path resolve(MinecraftServer server, String rawFile) {
        final Path path = Path.of(rawFile);
        if (path.isAbsolute()) {
            return path;
        }
        for (Path root : roots(server)) {
            final Path candidate = root.resolve(path).normalize();
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
        }
        return roots(server).getFirst().resolve(path).normalize();
    }

    private static List<Path> roots(MinecraftServer server) {
        return List.of(
                server.getFile("schematics"),
                server.getFile("blueprints"),
                server.getFile("config/crythst/blueprints"));
    }

    private static WorldEditOptions parseOptions(String token) {
        final WorldEditOptions base = WorldEditOptions.defaults().withReplaceAir(false);
        if (token == null || token.isBlank() || token.equalsIgnoreCase("skip-air")) {
            return base;
        }
        return switch (token.toLowerCase(Locale.ROOT)) {
            case "replace-air" -> base.withReplaceAir(true);
            case "silent" -> WorldEditOptions.silent().withReplaceAir(false);
            case "no-updates" -> WorldEditOptions.noUpdates().withReplaceAir(false);
            case "all-updates" -> WorldEditOptions.allUpdates().withReplaceAir(false);
            default -> throw new IllegalArgumentException(
                    "unknown blueprint option: " + token);
        };
    }

    private static List<String> optionSuggestions() {
        return List.of("skip-air", "replace-air", "silent", "no-updates", "all-updates");
    }

    private static java.util.concurrent.CompletableFuture<com.mojang.brigadier.suggestion.Suggestions> suggestFiles(
            MinecraftServer server,
            SuggestionContext source,
            com.mojang.brigadier.suggestion.SuggestionsBuilder builder) {
        final List<String> files = new ArrayList<>();
        for (Path root : roots(server)) {
            if (!Files.isDirectory(root)) {
                continue;
            }
            try (Stream<Path> stream = Files.list(root)) {
                stream.filter(Files::isRegularFile)
                        .filter(BlueprintCommand::looksLikeBlueprint)
                        .sorted()
                        .limit(SUGGESTION_LIMIT)
                        .forEach(path -> files.add(root.relativize(path).toString()));
            } catch (IOException ignored) {
                // Ignore optional directories that do not exist.
            }
        }
        return SuggestionContext.suggest(files, builder);
    }

    private static boolean looksLikeBlueprint(Path path) {
        final String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        return name.endsWith(".schem") || name.endsWith(".schematic")
                || name.endsWith(".litematic") || name.endsWith(".bp")
                || name.endsWith(".nbt");
    }

    private static String describe(Blueprint blueprint) {
        return "Blueprint " + blueprint.name()
                + " | format=" + blueprint.format().displayName()
                + " | size=" + blueprint.sizeX() + "x" + blueprint.sizeY() + "x" + blueprint.sizeZ()
                + " | blocks=" + blueprint.blockCount()
                + " | palette=" + blueprint.paletteSize()
                + " | blockEntities=" + blueprint.blockEntities().size()
                + " | unknownStates=" + blueprint.unknownStateCount()
                + " | skipped=" + blueprint.skippedBlockCount();
    }
}
