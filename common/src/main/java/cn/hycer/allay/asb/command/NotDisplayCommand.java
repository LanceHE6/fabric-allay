package cn.hycer.allay.asb.command;

import cn.hycer.allay.util.VersionCompat;
import cn.hycer.allay.config.AllayConfig;
import cn.hycer.allay.asb.config.ScoreboardItem;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.permissions.PermissionCheck;
import net.minecraft.server.permissions.Permissions;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

public class NotDisplayCommand {

    public static LiteralArgumentBuilder<CommandSourceStack> build() {
        return literal("notDisplay")
            .requires(Commands.hasPermission(new PermissionCheck.Require(Permissions.COMMANDS_GAMEMASTER)))
            .then(argument("displayName", VersionCompat.greedyStringArg())
                .suggests(ScoreboardCommand.DISPLAY_NAME_SUGGESTIONS)
                .executes(context -> {
                    String displayName = StringArgumentType.getString(context, "displayName");
                    ScoreboardItem item = AllayConfig.getInstance().getScoreboards().stream()
                        .filter(sb -> displayName.equals(sb.getDisplayName()))
                        .findFirst().orElse(null);

                    if (item == null) {
                        context.getSource().sendFailure(Component.literal("未找到榜单: " + displayName));
                        return 0;
                    }

                    boolean hidden = AllayConfig.getInstance().toggleScoreboardVisibility(item.getInternalName());
                    AllayConfig.getInstance().saveConfig();

                    String message = hidden
                        ? "已全局隐藏榜单: " + item.getDisplayName()
                        : "已全局显示榜单: " + item.getDisplayName();
                    context.getSource().sendSuccess(() -> Component.literal(message), false);
                    return 1;
                }));
    }
}
