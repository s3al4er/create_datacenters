package com.createdatacenters.content.isp;

import com.createdatacenters.util.Ipv4Util;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * World-wide ISP registry shared by every RIR block. Holds registered providers with their ASN and
 * IPv4 prefix. Stored on the overworld so all RIR blocks are naturally synchronized on the server.
 */
public class IspRegistryData extends SavedData {
    private static final String NAME = "create_datacenters_isp_registry";

    public record IspEntry(String name, int asn, String prefix, @Nullable UUID owner, String ownerName) {
        public boolean isOwned() {
            return owner != null;
        }
    }

    private final List<IspEntry> entries = new ArrayList<>();

    public static IspRegistryData get(Level level) {
        if (level == null || level.isClientSide || level.getServer() == null) return new IspRegistryData();
        ServerLevel overworld = level.getServer().overworld();
        return overworld.getDataStorage().computeIfAbsent(new SavedData.Factory<>(IspRegistryData::new, IspRegistryData::load, null), NAME);
    }

    public static IspRegistryData load(CompoundTag tag, HolderLookup.Provider registries) {
        IspRegistryData data = new IspRegistryData();
        boolean removedInvalid = false;
        ListTag list = tag.getList("providers", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag c = list.getCompound(i);
            String prefix = c.getString("prefix");
            // Disable legacy whole-Internet / special-use entries that were registered before validation existed.
            if (!Ipv4Util.isAnnounceable(prefix)) {
                removedInvalid = true;
                continue;
            }
            UUID owner = null;
            String rawOwner = c.getString("owner");
            if (!rawOwner.isEmpty()) {
                try {
                    owner = UUID.fromString(rawOwner);
                } catch (IllegalArgumentException ignored) {
                }
            }
            data.entries.add(new IspEntry(c.getString("name"), c.getInt("asn"), prefix,
                    owner, c.getString("ownerName")));
        }
        if (removedInvalid) data.setDirty();
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag list = new ListTag();
        for (IspEntry e : entries) {
            CompoundTag c = new CompoundTag();
            c.putString("name", e.name());
            c.putInt("asn", e.asn());
            c.putString("prefix", e.prefix());
            c.putString("owner", e.owner() == null ? "" : e.owner().toString());
            c.putString("ownerName", e.ownerName() == null ? "" : e.ownerName());
            list.add(c);
        }
        tag.put("providers", list);
        return tag;
    }

    public List<IspEntry> entries() {
        return List.copyOf(entries);
    }

    @Nullable
    public IspEntry find(int asn, String prefix) {
        for (IspEntry e : entries) {
            if (e.asn() == asn && e.prefix().equalsIgnoreCase(prefix)) return e;
        }
        return null;
    }

    public boolean isValidProvider(int asn, String prefix) {
        IspEntry entry = find(asn, prefix);
        return entry != null && Ipv4Util.isAnnounceable(entry.prefix());
    }

    /** Registers a provider; returns an error message or null on success. */
    @Nullable
    public String add(String name, int asn, String prefix) {
        return add(name, asn, prefix, null, "");
    }

    /** Registers a provider owned by the given player. */
    @Nullable
    public String add(String name, int asn, String prefix, @Nullable UUID owner, String ownerName) {
        String cleanName = name == null ? "" : name.trim();
        String cleanPrefix = prefix == null ? "" : prefix.trim();
        if (cleanName.isEmpty()) return "Provider name is empty";
        if (asn < 1 || asn > 65535) return "ASN must be 1..65535";
        Ipv4Util.Cidr cidr = Ipv4Util.parseCidr(cleanPrefix);
        if (cidr == null) return "Invalid IPv4 prefix (use CIDR like 203.114.0.0/24)";
        if (cidr.prefix() == 0 || cidr.network() == 0L) {
            return "Prefix " + cleanPrefix + " cannot be announced (0.0.0.0 and /0 prefixes are not allowed)";
        }
        if (Ipv4Util.isSpecialUse(cidr)) {
            return "Prefix " + cleanPrefix + " is a special-use (non-Internet) range and cannot be announced";
        }
        if (Ipv4Util.overlapsSpecialUse(cidr)) {
            return "Prefix " + cleanPrefix + " overlaps special-use (non-Internet) address space and cannot be announced";
        }
        for (IspEntry e : entries) {
            if (e.asn() == asn) return "ASN " + asn + " is already registered";
            if (e.prefix().equalsIgnoreCase(cleanPrefix)) return "Prefix " + cleanPrefix + " is already registered";
        }
        entries.add(new IspEntry(cleanName, asn, cleanPrefix, owner,
                ownerName == null ? "" : ownerName));
        setDirty();
        return null;
    }

    @Nullable
    public IspEntry findByAsn(int asn) {
        for (IspEntry e : entries) {
            if (e.asn() == asn) return e;
        }
        return null;
    }

    /**
     * Removes a provider by ASN, but only when the requester owns that ASN. Legacy entries that
     * were created before ownership tracking are removable only by a server operator.
     */
    @Nullable
    public String remove(int asn, @Nullable UUID requester, boolean operator) {
        IspEntry entry = findByAsn(asn);
        if (entry == null) return "ASN " + asn + " is not registered";
        if (entry.owner() != null) {
            if (requester == null || !entry.owner().equals(requester)) {
                String ownerName = entry.ownerName() == null || entry.ownerName().isEmpty()
                        ? "another player" : entry.ownerName();
                return "You cannot delete AS" + asn + ": it belongs to " + ownerName;
            }
        } else if (!operator) {
            return "AS" + asn + " has no owner and can only be removed by a server operator";
        }
        entries.remove(entry);
        setDirty();
        return null;
    }
}
