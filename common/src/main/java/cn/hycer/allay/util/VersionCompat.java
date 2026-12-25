package cn.hycer.allay.util;

import com.google.common.collect.ArrayListMultimap;
import com.google.common.collect.Multimap;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeMap;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * 跨 MC 版本的兼容适配层（26.1~26.4）。
 *
 * <ul>
 *   <li>26.3: {@code RecipeMap.create}、{@code ServerPlayer.drop} 签名变更</li>
 *   <li>26.4: {@code BlockState.getSoundType()} 迁移至 {@code BlockState.getSounds()} + {@code BlockSoundSets.GLASS}</li>
 *   <li>26.4: Brigadier 原始参数类型要求通过 {@code net.minecraft.commands.arguments.*Argument} 包装</li>
 * </ul>
 */
public final class VersionCompat {

    private static final Logger LOGGER = LoggerFactory.getLogger("allay-version-compat");

    private static Constructor<RecipeMap> recipeMapCtor;
    private static Method dropMethod;
    private static volatile boolean glassSoundInitialized;
    private static Method blockSoundMethod;
    private static Object glassSoundTarget;
    private static boolean glassSoundReturnsOptional;

    private VersionCompat() {}

    /**
     * 根据给定配方集合构建 {@link RecipeMap}（跨版本，26.1~26.4）。
     * 与旧版 {@code RecipeMap.create(Iterable)} 语义一致：直接按集合构建。
     */
    public static RecipeMap createRecipeMap(Collection<RecipeHolder<?>> values) {
        try {
            if (recipeMapCtor == null) {
                recipeMapCtor = RecipeMap.class.getDeclaredConstructor(
                        Multimap.class, Map.class);
                recipeMapCtor.setAccessible(true);
            }
            Multimap<RecipeType<?>, RecipeHolder<?>> byType = ArrayListMultimap.create();
            Map<ResourceKey<Recipe<?>>, RecipeHolder<?>> byKey = new HashMap<>();
            for (RecipeHolder<?> holder : values) {
                byType.put(holder.value().getType(), holder);
                byKey.put(holder.id(), holder);
            }
            return recipeMapCtor.newInstance(byType, byKey);
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException("Failed to construct RecipeMap reflectively", e);
        }
    }

    /**
     * 物品栏放不下时丢出物品（跨版本，26.1~26.4）。
     * 26.3 起 {@code ServerPlayer.drop(ItemStack, boolean)} 增加第三个参数
     * {@code Prediction}（枚举），旧版为 {@code boolean}。按方法签名动态匹配。
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static void dropItem(ServerPlayer player, ItemStack stack, boolean throwRandomly) {
        try {
            if (dropMethod == null) {
                Class<?> playerClass = ServerPlayer.class;
                Method fallback = null;
                for (Method m : playerClass.getMethods()) {
                    if (!m.getName().equals("drop")) continue;
                    Class<?>[] params = m.getParameterTypes();
                    if (params.length != 3) continue;
                    if (params[0] == ItemStack.class && params[1] == boolean.class) {
                        if (params[2] == boolean.class) {
                            dropMethod = m;               // 26.1 ~ 26.2
                            break;
                        }
                        fallback = m;                     // 26.3+: (ItemStack, boolean, Prediction)
                    }
                }
                if (dropMethod == null) dropMethod = fallback;
                if (dropMethod == null) {
                    throw new NoSuchMethodException("ServerPlayer.drop(ItemStack, boolean, ...)");
                }
            }
            Class<?> third = dropMethod.getParameterTypes()[2];
            if (third == boolean.class) {
                dropMethod.invoke(player, stack, throwRandomly, true);
            } else {
                Object prediction = Enum.valueOf(
                        (Class<? extends Enum>) third, "SERVER_ONLY");
                dropMethod.invoke(player, stack, throwRandomly, prediction);
            }
        } catch (ReflectiveOperationException e) {
            LOGGER.error("[VersionCompat] dropItem failed", e);
        }
    }

    /**
     * 判断方块音效是否为玻璃（跨版本，26.1~26.4）。
     * <ul>
     *   <li>26.1~26.3: {@code state.getSoundType() == SoundType.GLASS}</li>
     *   <li>26.4+: {@code state.getSounds().filter(BlockSoundSets.GLASS::equals).isPresent()}</li>
     * </ul>
     */
    public static boolean isGlassSound(BlockState state) {
        if (!glassSoundInitialized) {
            initGlassSoundCompat();
        }
        if (blockSoundMethod == null || glassSoundTarget == null) {
            return false;
        }
        try {
            Object res = blockSoundMethod.invoke(state);
            if (glassSoundReturnsOptional) {
                return res instanceof Optional<?> opt && opt.map(glassSoundTarget::equals).orElse(false);
            }
            return res == glassSoundTarget;
        } catch (ReflectiveOperationException e) {
            LOGGER.error("[VersionCompat] isGlassSound failed", e);
            return false;
        }
    }

    private static synchronized void initGlassSoundCompat() {
        if (glassSoundInitialized) return;
        try {
            Method getSounds = BlockState.class.getMethod("getSounds");
            Class<?> soundSetsClass = Class.forName("net.minecraft.world.level.block.sounds.BlockSoundSets");
            Field glassField = soundSetsClass.getField("GLASS");
            blockSoundMethod = getSounds;
            glassSoundTarget = glassField.get(null);
            glassSoundReturnsOptional = true;
            glassSoundInitialized = true;
            return;
        } catch (ReflectiveOperationException ignored) {
            // 回退到 26.1~26.3
        }
        try {
            Method getSoundType = BlockState.class.getMethod("getSoundType");
            Class<?> soundTypeClass = Class.forName("net.minecraft.world.level.block.SoundType");
            Field glassField = soundTypeClass.getField("GLASS");
            blockSoundMethod = getSoundType;
            glassSoundTarget = glassField.get(null);
            glassSoundReturnsOptional = false;
        } catch (ReflectiveOperationException e) {
            LOGGER.error("[VersionCompat] Failed to initialize glass sound compat", e);
        } finally {
            glassSoundInitialized = true;
        }
    }

    // ===== Brigadier 原始参数跨版本兼容（26.4 起要求 SerializableArgument 包装） =====

    @SuppressWarnings("unchecked")
    private static <T> ArgumentType<T> invokeVanillaArg(String className, String methodName, Class<?>[] paramTypes, Object... args) {
        try {
            Class<?> cls = Class.forName("net.minecraft.commands.arguments." + className);
            Method m = cls.getMethod(methodName, paramTypes);
            return (ArgumentType<T>) m.invoke(null, args);
        } catch (ReflectiveOperationException ignored) {
            return null;
        }
    }

    public static ArgumentType<Boolean> boolArg() {
        ArgumentType<Boolean> v264 = invokeVanillaArg("BooleanArgument", "bool", new Class<?>[0]);
        return v264 != null ? v264 : BoolArgumentType.bool();
    }

    public static ArgumentType<Integer> intArg(int min) {
        ArgumentType<Integer> v264 = invokeVanillaArg("IntegerArgument", "integer", new Class<?>[]{int.class}, min);
        return v264 != null ? v264 : IntegerArgumentType.integer(min);
    }

    public static ArgumentType<Double> doubleArg() {
        ArgumentType<Double> v264 = invokeVanillaArg("DoubleArgument", "doubleArg", new Class<?>[0]);
        return v264 != null ? v264 : DoubleArgumentType.doubleArg();
    }

    public static ArgumentType<String> wordArg() {
        ArgumentType<String> v264 = invokeVanillaArg("StringArgument", "word", new Class<?>[0]);
        return v264 != null ? v264 : StringArgumentType.word();
    }

    public static ArgumentType<String> stringArg() {
        ArgumentType<String> v264 = invokeVanillaArg("StringArgument", "string", new Class<?>[0]);
        return v264 != null ? v264 : StringArgumentType.string();
    }

    public static ArgumentType<String> greedyStringArg() {
        ArgumentType<String> v264 = invokeVanillaArg("StringArgument", "greedyString", new Class<?>[0]);
        return v264 != null ? v264 : StringArgumentType.greedyString();
    }

    /**
     * 跨版本包装自定义命令补全（26.4 起要求 CustomSuggestion$BrigadierWrapper，代理 non-sealed 的 ServerOnlyCustomSuggestion）。
     */
    @SuppressWarnings("unchecked")
    public static SuggestionProvider<CommandSourceStack> wrapSuggestion(SuggestionProvider<CommandSourceStack> provider) {
        try {
            Class<?> serverOnlyClass = Class.forName("net.minecraft.commands.suggestions.ServerOnlyCustomSuggestion");
            Class<?> providersClass = Class.forName("net.minecraft.commands.suggestions.SuggestionProviders");
            Class<?> askServerClass = Class.forName("net.minecraft.commands.suggestions.AskServer");
            Object askServerInstance = askServerClass.getField("INSTANCE").get(null);
            Method serverOnlyMethod = providersClass.getMethod("serverOnly", serverOnlyClass);

            Object proxy = Proxy.newProxyInstance(
                    serverOnlyClass.getClassLoader(),
                    new Class<?>[]{serverOnlyClass},
                    (p, method, args) -> {
                        String name = method.getName();
                        if ("generate".equals(name) && args != null) {
                            if (args.length == 2) {
                                return provider.getSuggestions((CommandContext<CommandSourceStack>) args[0], (SuggestionsBuilder) args[1]);
                            }
                            if (args.length == 3) {
                                return provider.getSuggestions((CommandContext<CommandSourceStack>) args[1], (SuggestionsBuilder) args[2]);
                            }
                        }
                        if ("serializable".equals(name)) {
                            return askServerInstance;
                        }
                        if ("toBrigadier".equals(name)) {
                            return java.lang.reflect.InvocationHandler.invokeDefault(p, method, args);
                        }
                        if ("toString".equals(name)) {
                            return "AllayCustomSuggestionProxy";
                        }
                        if ("hashCode".equals(name)) {
                            return System.identityHashCode(p);
                        }
                        if ("equals".equals(name)) {
                            return p == args[0];
                        }
                        return null;
                    }
            );
            return (SuggestionProvider<CommandSourceStack>) serverOnlyMethod.invoke(null, proxy);
        } catch (ReflectiveOperationException ignored) {
            return provider;
        }
    }
}
