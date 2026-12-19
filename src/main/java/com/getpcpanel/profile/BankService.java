package com.getpcpanel.profile;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

import javax.annotation.Nullable;

import com.getpcpanel.profile.dto.Bank;
import com.getpcpanel.profile.dto.ControlBanks;

import jakarta.enterprise.context.ApplicationScoped;

/**
 * Which bank each control runs, by device and control: 0 is the control's own actions. Kept in memory only, so switching
 * a bank never writes the save; every run starts on the first bank.
 */
@ApplicationScoped
public class BankService {
    private record Key(String serial, int control) {
    }

    private final Map<Key, Integer> active = new ConcurrentHashMap<>();

    public int activeIndex(String serial, int control) {
        return active.getOrDefault(new Key(serial, control), 0);
    }

    public void setActive(String serial, int control, int index) {
        if (index <= 0) {
            active.remove(new Key(serial, control));
        } else {
            active.put(new Key(serial, control), index);
        }
    }

    /** Keeps a control on the bank it runs when its banks are edited: where that bank moved, or its own actions once it is gone. */
    public void follow(String serial, int control, @Nullable ControlBanks before, @Nullable ControlBanks after) {
        var index = activeIndex(serial, control);
        if (index <= 0 || before == null || before.getBanks() == null || index > before.getBanks().size()) {
            return;
        }
        var id = before.getBanks().get(index - 1).getId();
        var banks = after == null || after.getBanks() == null ? List.<Bank>of() : after.getBanks();
        var moved = 0;
        for (var i = 0; i < banks.size(); i++) {
            if (Objects.equals(banks.get(i).getId(), id)) {
                moved = i + 1;
                break;
            }
        }
        setActive(serial, control, moved);
    }

    /** Moves {@code delta} banks along, wrapping around {@code count} banks; returns the new index. */
    public int step(String serial, int control, int count, int delta) {
        if (count <= 0) {
            return 0;
        }
        var current = Math.clamp(activeIndex(serial, control), 0, count - 1);
        var next = Math.floorMod(current + delta, count);
        setActive(serial, control, next);
        return next;
    }
}
