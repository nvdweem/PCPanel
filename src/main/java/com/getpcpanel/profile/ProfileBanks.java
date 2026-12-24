package com.getpcpanel.profile;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.UnaryOperator;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import com.getpcpanel.commands.Commands;
import com.getpcpanel.commands.command.Command;
import com.getpcpanel.integration.profile.command.CommandSelectBank;
import com.getpcpanel.profile.dto.Bank;
import com.getpcpanel.profile.dto.ControlBanks;

/**
 * The banks of a profile. A bank is a name: banks with the same name on different controls are the same bank, and
 * {@link Profile#getBankOrder()} puts them in one order. A control's banks follow that order, its first one being its own
 * actions ({@link ControlBanks#getFirstName()}), the others in {@link ControlBanks#getBanks()}.
 */
public final class ProfileBanks {
    private ProfileBanks() {
    }

    /** The name of bank {@code index} of a control (0 its own actions); an unnamed one is "Bank n". */
    public static String name(ControlBanks banks, int index) {
        var name = index == 0 ? banks.getFirstName() : banks.getBanks().get(index - 1).getName();
        return StringUtils.defaultIfBlank(name, "Bank " + (index + 1)).strip();
    }

    /** The names of a control's banks, its own actions first. */
    public static List<String> names(@Nullable ControlBanks banks) {
        var names = new ArrayList<String>();
        if (!hasBanks(banks)) {
            return names;
        }
        for (var i = 0; i <= banks.getBanks().size(); i++) {
            names.add(name(banks, i));
        }
        return names;
    }

    /** Whether a control has banks: a named first bank, or further ones. */
    public static boolean hasBanks(@Nullable ControlBanks banks) {
        return banks != null && (StringUtils.isNotBlank(banks.getFirstName()) || banks.getBanks() != null && !banks.getBanks().isEmpty());
    }

    /** The index of the bank named {@code name} on a control (0 its own actions), or -1. */
    public static int indexOf(@Nullable ControlBanks banks, @Nullable String name) {
        if (name == null || !hasBanks(banks)) {
            return -1;
        }
        var names = names(banks);
        for (var i = 0; i < names.size(); i++) {
            if (names.get(i).equalsIgnoreCase(name)) {
                return i;
            }
        }
        return -1;
    }

    /** The profile's banks in order: its order, then any name a control has that the order lacks. */
    public static List<String> order(Profile profile) {
        var order = new LinkedHashSet<String>();
        if (profile.getBankOrder() != null) {
            profile.getBankOrder().stream().filter(StringUtils::isNotBlank).forEach(order::add);
        }
        for (var control : new TreeSet<>(profile.getBanks().keySet())) {
            for (var name : names(profile.getBanks().get(control))) {
                if (order.stream().noneMatch(name::equalsIgnoreCase)) {
                    order.add(name);
                }
            }
        }
        return List.copyOf(order);
    }

    /** The bank names of {@code active} in order, then those of {@code base} it lacks. */
    public static List<String> order(Profile active, @Nullable Profile base) {
        var order = new ArrayList<>(order(active));
        if (base != null) {
            for (var name : order(base)) {
                if (order.stream().noneMatch(name::equalsIgnoreCase)) {
                    order.add(name);
                }
            }
        }
        return order;
    }

    /** Gives every Select bank action of the profile the bank {@code rename} makes of its bank. */
    public static void renameInActions(Profile profile, UnaryOperator<String> rename) {
        List<Map<Integer, Commands>> maps = List.of(profile.getDialData(), profile.getButtonData(), profile.getDblButtonData(),
                profile.getHoldButtonData(), profile.getReleaseButtonData());
        maps.forEach(map -> map.replaceAll((control, commands) -> renamed(commands, rename)));
        for (var banks : profile.getBanks().values()) {
            if (banks == null) {
                continue;
            }
            for (var bank : banks.getBanks()) {
                if (bank != null) {
                    bank.setDialData(renamed(bank.getDialData(), rename));
                    bank.setButtonData(renamed(bank.getButtonData(), rename));
                    bank.setDblButtonData(renamed(bank.getDblButtonData(), rename));
                    bank.setHoldButtonData(renamed(bank.getHoldButtonData(), rename));
                    bank.setReleaseButtonData(renamed(bank.getReleaseButtonData(), rename));
                }
            }
        }
    }

    @Nullable
    private static Commands renamed(@Nullable Commands commands, UnaryOperator<String> rename) {
        if (commands == null || commands.getCommands().stream().noneMatch(CommandSelectBank.class::isInstance)) {
            return commands;
        }
        var changed = false;
        var list = new ArrayList<Command>();
        for (var command : commands.getCommands()) {
            if (command instanceof CommandSelectBank select && select.getBank() != null) {
                var name = rename.apply(select.getBank());
                if (name != null && !name.equals(select.getBank())) {
                    list.add(new CommandSelectBank(name));
                    changed = true;
                    continue;
                }
            }
            list.add(command);
        }
        return changed ? new Commands(list, commands.getType()) : commands;
    }

    private static String unique(String name, Set<String> taken) {
        var result = name;
        for (var n = 2; !taken.add(result.toLowerCase()); n++) {
            result = name + " " + n;
        }
        return result;
    }

    /**
     * Puts every control's banks in the profile's order, its first bank there becoming its own actions, and keeps in the
     * order only the names a control has. Returns the controls whose own actions changed.
     */
    public static Set<Integer> normalize(Profile profile) {
        var order = order(profile);
        var used = new HashSet<String>();
        var swapped = new TreeSet<Integer>();
        for (var entry : List.copyOf(profile.getBanks().entrySet())) {
            var control = entry.getKey();
            var banks = entry.getValue();
            if (!hasBanks(banks)) {
                profile.getBanks().remove(control);
                continue;
            }
            names(banks).forEach(n -> used.add(n.toLowerCase()));
            if (sort(profile, control, banks, order)) {
                swapped.add(control);
            }
        }
        profile.setBankOrder(new ArrayList<>(order.stream().filter(n -> used.contains(n.toLowerCase())).toList()));
        return swapped;
    }

    /** Sorts a control's banks by {@code order}; true when its own actions changed. */
    private static boolean sort(Profile profile, int control, ControlBanks banks, List<String> order) {
        var sets = new ArrayList<Bank>();
        sets.add(new Bank(null, name(banks, 0), profile.getDialData().get(control), profile.getButtonData().get(control),
                profile.getDblButtonData().get(control), profile.getHoldButtonData().get(control), profile.getReleaseButtonData().get(control)));
        for (var i = 0; i < banks.getBanks().size(); i++) {
            var bank = banks.getBanks().get(i);
            bank.setName(name(banks, i + 1));
            sets.add(bank);
        }
        var own = sets.getFirst();
        sets.sort((a, b) -> Integer.compare(position(order, a.getName()), position(order, b.getName())));
        var first = sets.getFirst();
        var changed = first != own;
        if (changed) {
            // the bank first in the order becomes the control's own actions, and its own actions a further bank
            own.setId(first.getId());
            put(profile.getDialData(), control, first.getDialData());
            put(profile.getButtonData(), control, first.getButtonData());
            put(profile.getDblButtonData(), control, first.getDblButtonData());
            put(profile.getHoldButtonData(), control, first.getHoldButtonData());
            put(profile.getReleaseButtonData(), control, first.getReleaseButtonData());
        }
        banks.setFirstName(first.getName());
        banks.setBanks(new ArrayList<>(sets.subList(1, sets.size())));
        return changed;
    }

    private static int position(List<String> order, String name) {
        for (var i = 0; i < order.size(); i++) {
            if (order.get(i).equalsIgnoreCase(name)) {
                return i;
            }
        }
        return order.size();
    }

    private static void put(Map<Integer, Commands> map, int control, @Nullable Commands commands) {
        if (commands == null) {
            map.remove(control);
        } else {
            map.put(control, commands);
        }
    }

    /** Renames bank {@code from} to {@code to} on every control and in the order; false when there is no such bank or the name is taken. */
    public static boolean rename(Profile profile, String from, String to) {
        var name = StringUtils.strip(to);
        if (StringUtils.isBlank(name) || StringUtils.isBlank(from)) {
            return false;
        }
        var order = order(profile);
        if (order.stream().noneMatch(from::equalsIgnoreCase)
                || !from.equalsIgnoreCase(name) && order.stream().anyMatch(name::equalsIgnoreCase)) {
            return false;
        }
        for (var banks : profile.getBanks().values()) {
            if (banks == null) {
                continue;
            }
            if (name(banks, 0).equalsIgnoreCase(from)) {
                banks.setFirstName(name);
            }
            for (var bank : banks.getBanks()) {
                if (bank != null && from.equalsIgnoreCase(StringUtils.strip(bank.getName()))) {
                    bank.setName(name);
                }
            }
        }
        profile.setBankOrder(new ArrayList<>(order.stream().map(n -> n.equalsIgnoreCase(from) ? name : n).toList()));
        renameInActions(profile, bank -> bank.equalsIgnoreCase(from) ? name : bank);
        return true;
    }

    /** Puts the banks in {@code names} order (names it leaves out keep their place after them); returns the controls whose own actions changed. */
    public static Set<Integer> reorder(Profile profile, List<String> names) {
        var order = new ArrayList<String>();
        var known = order(profile);
        for (var name : names) {
            known.stream().filter(name::equalsIgnoreCase).findFirst().filter(n -> !order.contains(n)).ifPresent(order::add);
        }
        known.stream().filter(n -> !order.contains(n)).forEach(order::add);
        profile.setBankOrder(order);
        return normalize(profile);
    }
}
