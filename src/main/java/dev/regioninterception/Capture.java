package dev.regioninterception;

import org.bukkit.Material;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Состояние одного активного захвата. */
public final class Capture {

    public enum Side { WEST, EAST, NORTH, SOUTH }

    /** REACHED — слои дошли до блока региона, игрок может его сломать и забрать регион. */
    public enum State { WAITING_PAYMENT, COOLDOWN, REACHED }

    final UUID id;
    final UUID worldId;
    final int x, y, z;
    final UUID owner;
    final String ownerName;
    final String regionId;
    final Side side;

    /** id регионов WorldGuard, созданных для захватчика из забранных слоёв */
    final List<String> layerIds = new ArrayList<>();

    int stage;                       // сколько этапов уже пройдено
    State state = State.WAITING_PAYMENT;
    long deadline;                   // крайний срок оплаты ресурса (мс), 0 = без ограничения
    long endTime;                    // когда закончится задержка (мс)
    Material reqMaterial = Material.DIAMOND;
    int reqAmount = 1;

    Capture(UUID id, UUID worldId, int x, int y, int z, UUID owner, String ownerName,
            String regionId, Side side) {
        this.id = id;
        this.worldId = worldId;
        this.x = x;
        this.y = y;
        this.z = z;
        this.owner = owner;
        this.ownerName = ownerName;
        this.regionId = regionId;
        this.side = side;
    }
}
