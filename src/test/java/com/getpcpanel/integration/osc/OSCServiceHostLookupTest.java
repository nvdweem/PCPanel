package com.getpcpanel.integration.osc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.getpcpanel.integration.osc.dto.OSCConnectionInfo;
import com.getpcpanel.profile.Save;
import com.getpcpanel.profile.SaveService;

import jakarta.enterprise.inject.Vetoed;

class OSCServiceHostLookupTest {
    @Test
    void aHostFoundLaterGetsTheMessages() throws Exception {
        try (var receiver = new DatagramSocket(0, InetAddress.getLoopbackAddress())) {
            var save = new Save();
            save.setOscEnabled(true);
            save.setOscListenPort(null);
            save.setOscConnections(List.of(new OSCConnectionInfo("mixer.test", receiver.getLocalPort())));
            var osc = new LateHostService(save);

            osc.saveChanged(null);
            osc.findHosts();
            osc.send("/before", 0.5f);

            osc.known = true;
            osc.findHosts();
            osc.findHosts(); // nothing left to find, so the target is not added twice
            osc.send("/first", 0.5f);
            osc.send("/second", 0.5f);

            // In order, so a message sent before, or one sent twice, would show up in place of these.
            receiver.setSoTimeout(5_000);
            assertEquals("/first", receive(receiver));
            assertEquals("/second", receive(receiver));
        }
    }

    private static String receive(DatagramSocket socket) throws Exception {
        var packet = new DatagramPacket(new byte[256], 256);
        socket.receive(packet);
        var text = new String(packet.getData(), 0, packet.getLength(), StandardCharsets.US_ASCII);
        return text.substring(0, text.indexOf(0));
    }

    /** Finds its host only once {@link #known}. */
    @Vetoed
    private static final class LateHostService extends OSCService {
        private boolean known;

        private LateHostService(Save save) {
            saveService = mock(SaveService.class);
            when(saveService.get()).thenReturn(save);
        }

        @Override
        InetAddress lookUp(String host) throws UnknownHostException {
            if (!known) {
                throw new UnknownHostException(host);
            }
            return InetAddress.getLoopbackAddress();
        }
    }
}
