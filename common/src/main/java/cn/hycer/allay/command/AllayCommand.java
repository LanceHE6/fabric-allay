package cn.hycer.allay.command;

import cn.hycer.allay.util.VersionCompat;
import cn.hycer.allay.asb.command.HideCommand;
import cn.hycer.allay.asb.command.ScoreboardCommand;
import cn.hycer.allay.asb.command.SetCommand;
import cn.hycer.allay.cbm.command.handler.*;
import cn.hycer.allay.cbm.command.tree.*;
import cn.hycer.allay.config.AllayConfig;
import cn.hycer.allay.feature.FeatureManager;
import cn.hycer.allay.feature.HereManager;
import cn.hycer.allay.feature.DistanceMeasure;
import cn.hycer.allay.feature.FeatureNotifier;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import cn.hycer.allay.feature.recipe.CraftRecipes;
import cn.hycer.allay.tk.TrialKeeperCommand;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.tree.LiteralCommandNode;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.*;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.ShapedRecipe;

import java.util.function.Supplier;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

public class AllayCommand {

    public static void register() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {
            // ── Sub-trees ────────────────────────────────

            var asb = literal("asb");
            asb.then(literal("ui").executes(AllayChatInterface::showAsbMenu));
            asb.then(SetCommand.build());
            asb.then(ScoreboardCommand.build());
            asb.then(HideCommand.build());

            var cbot = literal("cbot").executes(ChatInterface::showMainMenu);
            BotCommandTree.addNodes(cbot);
            BatchCommandTree.addNodes(cbot);
            UiCommandTree.addNodes(cbot);
            AutoLoadCommandTree.addNodes(cbot);
            GroupCommandTree.addNodes(cbot);

            var tk = literal("tk");
            tk.then(literal("ui")
                    .executes(AllayChatInterface::showTkMenu)
                    .then(literal("confirm-restore")
                            .then(argument("name", VersionCompat.wordArg())
                                    .executes(ctx -> AllayChatInterface.confirmRestore(
                                            ctx, StringArgumentType.getString(ctx, "name")))))
                    .then(literal("confirm-delete")
                            .then(argument("name", VersionCompat.wordArg())
                                    .executes(ctx -> AllayChatInterface.confirmDelete(
                                            ctx, StringArgumentType.getString(ctx, "name")))))
                    .then(literal("confirm-clear-all")
                            .executes(AllayChatInterface::confirmClearAll)));
            tk.then(TrialKeeperCommand.buildRemove());
            tk.then(TrialKeeperCommand.buildRestore());
            tk.then(TrialKeeperCommand.buildList());
            tk.then(TrialKeeperCommand.buildClear());

            // ── Feature toggles ──────────────────────────

            // Temporary toggle: /allay fragileObsidian true|false
            var fragileObsidian = literal("fragileObsidian")
                    .then(argument("value", VersionCompat.boolArg())
                            .executes(ctx -> featureToggle(ctx, "fragileObsidian",
                                    "易碎黑曜石", BoolArgumentType.getBool(ctx, "value"))));

            var superTNT = literal("superTNT")
                    .then(argument("value", VersionCompat.boolArg())
                            .executes(ctx -> featureToggle(ctx, "superTNT",
                                    "超级TNT", BoolArgumentType.getBool(ctx, "value"))));

            var fragileGlass = literal("fragileGlass")
                    .then(argument("value", VersionCompat.boolArg())
                            .executes(ctx -> featureToggle(ctx, "fragileGlass",
                                    "易碎玻璃", BoolArgumentType.getBool(ctx, "value"))));

            var experienceBottle = literal("experienceBottle")
                    .then(argument("value", VersionCompat.boolArg())
                            .executes(ctx -> featureToggle(ctx, "experienceBottle",
                                    "经验玻璃瓶", BoolArgumentType.getBool(ctx, "value"))));

            var phantomSuppressor = literal("phantomSuppressor")
                    .then(argument("value", VersionCompat.boolArg())
                            .executes(ctx -> featureToggle(ctx, "phantomSuppressor",
                                    "幻翼抑制器", BoolArgumentType.getBool(ctx, "value"))));

            var patrolSuppressor = literal("patrolSuppressor")
                    .then(argument("value", VersionCompat.boolArg())
                            .executes(ctx -> featureToggle(ctx, "patrolSuppressor",
                                    "灾厄巡逻队抑制器", BoolArgumentType.getBool(ctx, "value"))));

            var jungleSaplingDropRate = literal("jungleSaplingDropRate")
                    .then(argument("value", VersionCompat.boolArg())
                            .executes(ctx -> featureToggle(ctx, "jungleSaplingDropRate",
                                    "丛林树苗爆率调整", BoolArgumentType.getBool(ctx, "value"))));

            // Recipe toggles: /allay elytraRecipe true|false, /allay spongeRecipe true|false
            var elytraRecipe = literal("elytraRecipe")
                    .then(argument("value", VersionCompat.boolArg())
                            .executes(ctx -> recipeToggle(ctx, "elytraRecipe",
                                    "鞘翅合成", CraftRecipes.ELYTRA_KEY,
                                    CraftRecipes::buildElytraRecipeHolder,
                                    BoolArgumentType.getBool(ctx, "value"))));

            var spongeRecipe = literal("spongeRecipe")
                    .then(argument("value", VersionCompat.boolArg())
                            .executes(ctx -> recipeToggle(ctx, "spongeRecipe",
                                    "海绵合成", CraftRecipes.SPONGE_KEY,
                                    CraftRecipes::buildSpongeRecipeHolder,
                                    BoolArgumentType.getBool(ctx, "value"))));

            // Per-player toggle: /allay damageIndicator true|false
            var damageIndicator = literal("damageIndicator")
                    .then(argument("value", VersionCompat.boolArg())
                            .executes(ctx -> {
                                var player = ctx.getSource().getPlayerOrException();
                                boolean v = BoolArgumentType.getBool(ctx, "value");
                                cn.hycer.allay.feature.PlayerPrefs.setDamageIndicator(player.getUUID(), v);
                                ctx.getSource().sendSuccess(
                                    () -> Component.literal("伤害跳字已" + (v ? "开启" : "关闭")), false);
                                return 1;
                            }));

            // Permanent: /allay setDefault <rule> true|false
            var setDefault = literal("setDefault")
                    .then(argument("rule", VersionCompat.wordArg())
                            .then(argument("value", VersionCompat.boolArg())
                                    .executes(ctx -> setFeatureDefault(ctx,
                                            StringArgumentType.getString(ctx, "rule"),
                                            BoolArgumentType.getBool(ctx, "value")))));

            // Remove permanent: /allay removeDefault <rule>
            var removeDefault = literal("removeDefault")
                    .then(argument("rule", VersionCompat.wordArg())
                            .executes(ctx -> removeFeatureDefault(ctx,
                                    StringArgumentType.getString(ctx, "rule"))));

            // ── /allay dist ──────────────────────────────────
            // /allay dist                  — 射线测距 (脚底 -> 准星所指方块)
            // /allay dist <pos1> <pos2>     — 两点测距
            var dist = literal("dist")
                    .executes(ctx -> {
                        ServerPlayer player = ctx.getSource().getPlayerOrException();
                        return DistanceMeasure.executeRaycast(player);
                    })
                    .then(argument("pos1", BlockPosArgument.blockPos())
                            .then(argument("pos2", BlockPosArgument.blockPos())
                                    .executes(ctx -> {
                                        ServerPlayer player = ctx.getSource().getPlayerOrException();
                                        var p1 = BlockPosArgument.getLoadedBlockPos(ctx, "pos1");
                                        var p2 = BlockPosArgument.getLoadedBlockPos(ctx, "pos2");
                                        return DistanceMeasure.executeTwoPoints(player, p1, p2);
                                    })));

            // ── /allay here ──────────────────────────────────
            // /allay here [to <target>] — broadcast position, optional direction to target

            var here = literal("here")
                    .executes(ctx -> {
                        ServerPlayer player = ctx.getSource().getPlayerOrException();
                        HereManager.execute(player, null);
                        ctx.getSource().sendSuccess(
                                () -> Component.literal("已广播你的位置"), false);
                        return 1;
                    })
                    .then(literal("to")
                        .then(argument("target", VersionCompat.wordArg())
                            .executes(ctx -> {
                                ServerPlayer player = ctx.getSource().getPlayerOrException();
                                String targetName = StringArgumentType.getString(ctx, "target");
                                ServerPlayer target = ctx.getSource().getServer().getPlayerList()
                                        .getPlayerByName(targetName);
                                if (target == null) {
                                    ctx.getSource().sendFailure(Component.literal("玩家不在线"));
                                    return 0;
                                }
                                HereManager.execute(player, target);
                                ctx.getSource().sendSuccess(
                                        () -> Component.literal("已对 " + target.getScoreboardName() + " 发送你的位置"), false);
                                return 1;
                            })));

            LiteralCommandNode<CommandSourceStack> allayNode = dispatcher.register(
                literal("allay")
                    .executes(AllayChatInterface::showMainMenu)
                    .then(literal("help").executes(AllayChatInterface::showHelp))
                    .then(literal("config").executes(AllayChatInterface::showConfig))
                    .then(literal("features").executes(AllayChatInterface::showFeatureList))
                    .then(fragileObsidian)
                    .then(superTNT)
                    .then(fragileGlass)
                    .then(experienceBottle)
                    .then(phantomSuppressor)
                    .then(patrolSuppressor)
                    .then(jungleSaplingDropRate)
                    .then(elytraRecipe)
                    .then(spongeRecipe)
                    .then(damageIndicator)
                    .then(setDefault)
                    .then(removeDefault)
                    .then(dist)
                    .then(here)
                    .then(asb)
                    .then(cbot)
                    .then(tk)
            );

            dispatcher.register(literal("asb").redirect(
                    dispatcher.getRoot().getChild("allay").getChild("asb")));
            dispatcher.register(literal("cbot").redirect(
                    dispatcher.getRoot().getChild("allay").getChild("cbot")));
            dispatcher.register(literal("trialkeeper").redirect(
                    dispatcher.getRoot().getChild("allay").getChild("tk")));
            dispatcher.register(literal("dist").redirect(
                    dispatcher.getRoot().getChild("allay").getChild("dist")));
            dispatcher.register(literal("here").redirect(
                    dispatcher.getRoot().getChild("allay").getChild("here")));
        });
    }

    // ── Feature toggle helpers ──────────────────────────────────

    /** Temporary toggle: changes runtime only, shows "永久更改？" clickable link. */
    private static int featureToggle(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx,
                                      String ruleName, String displayName, boolean value) {
        var src = ctx.getSource();
        var mgr = FeatureManager.getInstance();

        if ("fragileObsidian".equals(ruleName)) mgr.setFragileObsidian(value);
        else if ("superTNT".equals(ruleName)) mgr.setSuperTNT(value);
        else if ("fragileGlass".equals(ruleName)) mgr.setFragileGlass(value);
        else if ("experienceBottle".equals(ruleName)) mgr.setExperienceBottle(value);
        else if ("phantomSuppressor".equals(ruleName)) mgr.setPhantomSuppressor(value);
        else if ("patrolSuppressor".equals(ruleName)) mgr.setPatrolSuppressor(value);
        else if ("jungleSaplingDropRate".equals(ruleName)) mgr.setJungleSaplingDropRate(value);

        String permCmd = "/allay setDefault " + ruleName + " " + value;
        MutableComponent msg = Component.literal(displayName + "已" + (value ? "开启" : "关闭"))
                .append(Component.literal("  [永久更改？]")
                        .withStyle(s -> s
                                .withClickEvent(new ClickEvent.SuggestCommand(permCmd))
                                .withHoverEvent(new HoverEvent.ShowText(Component.literal(permCmd)))
                                .withColor(TextColor.fromRgb(0x5555FF))));

        src.sendSuccess(() -> msg, false);
        String playerName = src.getTextName();
        FeatureNotifier.broadcastFeatureChange(src.getServer(), playerName, displayName, value);
        return 1;
    }

    /**
     * Recipe toggle: 更新 FeatureManager + 即时注入/移除配方并广播配方书，
     * 同样提供「永久更改？」可点击链接。
     */
    private static int recipeToggle(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx,
                                    String ruleName, String displayName,
                                    ResourceKey<Recipe<?>> recipeKey,
                                    Supplier<RecipeHolder<ShapedRecipe>> holderFactory,
                                    boolean value) {
        var src = ctx.getSource();
        var mgr = FeatureManager.getInstance();

        if ("elytraRecipe".equals(ruleName)) mgr.setElytraRecipe(value);
        else if ("spongeRecipe".equals(ruleName)) mgr.setSpongeRecipe(value);

        // 即时生效：注入或移除配方，并向在线玩家广播配方书变更
        CraftRecipes.applySingle(src.getServer(), recipeKey, holderFactory.get(), value);

        String permCmd = "/allay setDefault " + ruleName + " " + value;
        MutableComponent msg = Component.literal(displayName + "已" + (value ? "开启" : "关闭"))
                .append(Component.literal("  [永久更改？]")
                        .withStyle(s -> s
                                .withClickEvent(new ClickEvent.SuggestCommand(permCmd))
                                .withHoverEvent(new HoverEvent.ShowText(Component.literal(permCmd)))
                                .withColor(TextColor.fromRgb(0x5555FF))));

        src.sendSuccess(() -> msg, false);
        String playerName = src.getTextName();
        FeatureNotifier.broadcastFeatureChange(src.getServer(), playerName, displayName, value);
        return 1;
    }

    /** Permanently set a feature default (persisted to config + updates runtime). */
    private static int setFeatureDefault(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx,
                                          String rule, boolean value) {
        var src = ctx.getSource();
        var cfg = AllayConfig.getInstance();
        var mgr = FeatureManager.getInstance();

        cfg.setFeatureDefault(rule, value);
        mgr.reloadDefaults();

        src.sendSuccess(() -> Component.literal("已将 " + rule + " 永久设为 " + value), true);
        String playerName = src.getTextName();
        String display = FeatureNotifier.getFeatureDisplayName(rule);
        FeatureNotifier.broadcastDefaultChange(src.getServer(), playerName, rule, display, value);
        return 1;
    }

    /** Remove a persisted default, reverting to false. */
    private static int removeFeatureDefault(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx,
                                             String rule) {
        var src = ctx.getSource();
        var cfg = AllayConfig.getInstance();
        var mgr = FeatureManager.getInstance();

        cfg.removeFeatureDefault(rule);
        mgr.reloadDefaults();

        src.sendSuccess(() -> Component.literal("已移除 " + rule + " 的永久设置，恢复为 false"), true);
        return 1;
    }
}
