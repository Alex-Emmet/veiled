package net.methanium.veiled.infrastructure.navigation.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class NavigationSourceDisposalTest {
    @Test void retriesOnlyTheUnfinishedStage() throws Exception {
        var closes = new ArrayList<String>();
        var disposal = new NavigationSourceDisposal(() -> {
            closes.add("reader");
            if (closes.size() == 1) throw new IOException("Reader busy");
        }, () -> {
            closes.add("pin");
            if (closes.size() == 3) throw new IOException("Pin busy");
        });

        assertThrows(IOException.class, disposal::close);
        assertEquals(List.of("reader"), closes);
        assertThrows(IOException.class, disposal::close);
        disposal.close();
        disposal.close();
        assertEquals(List.of("reader", "reader", "pin", "pin"), closes);
    }
}
