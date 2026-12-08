package net.liquidity.guard;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerAdvancementDoneEvent;

import java.lang.reflect.Method;
import java.util.function.Predicate;

/**
 * Hides the chat announcement of an advancement earned while the player is not logged in with AuthMe
 * (e.g. "Getting an Upgrade" from items that exist before login), so other players cannot learn what
 * someone owns before they authenticate. The advancement itself is still granted; only the broadcast
 * is removed. Uses Paper's PlayerAdvancementDoneEvent#message(Component) through reflection, so the
 * same source still loads on Paper 1.12 (where it does nothing).
 */
final class AdvancementGuard implements Listener {

    private final Predicate<Player> authenticated;
    private final Method setMessage;

    AdvancementGuard(Predicate<Player> authenticated) {
        this.authenticated = authenticated;
        this.setMessage = findSetter();
    }

    static Method findSetter() {
        try {
            Class<?> component = Class.forName("net.kyori.adventure.text.Component");
            return PlayerAdvancementDoneEvent.class.getMethod("message", component);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            return null;
        }
    }

    boolean active() {
        return setMessage != null;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onAdvancement(PlayerAdvancementDoneEvent event) {
        if (setMessage == null || authenticated.test(event.getPlayer())) {
            return;
        }
        try {
            setMessage.invoke(event, new Object[]{null});
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // never break the event; worst case the announcement stays visible
        }
    }
}
