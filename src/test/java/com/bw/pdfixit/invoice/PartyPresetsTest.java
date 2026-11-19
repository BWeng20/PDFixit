package com.bw.pdfixit.invoice;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Loading and saving the party presets of {@link InvoiceData}: one list for sellers and buyers.
 */
class PartyPresetsTest {

    @TempDir
    Path dir;

    @Test
    void saveAndLoad() throws Exception {
        Party a = InvoiceDataTest.sample().seller;
        a.asBuyer = false;
        Party b = InvoiceDataTest.sample().buyer;
        b.asSeller = false;
        Party both = new Party();
        both.name = "Second Testfirma";
        both.country = "AT";

        // The directory is created.
        Path file = dir.resolve("settings").resolve("parties.json");
        InvoiceData.saveParties(file, List.of(a, b, both));
        String json = Files.readString(file, StandardCharsets.UTF_8);
        Assertions.assertTrue(json.contains("\"parties\""), json);
        Assertions.assertFalse(json.contains("null"), "empty values are not written: " + json);
        Assertions.assertTrue(json.contains("\"asBuyer\" : false"), "false flags are written: " + json);

        List<Party> loaded = InvoiceData.loadParties(file);
        Assertions.assertEquals(3, loaded.size());
        Party la = loaded.get(0);
        Assertions.assertEquals(a.name, la.name);
        Assertions.assertEquals(a.city, la.city);
        Assertions.assertEquals(a.vatId, la.vatId);
        Assertions.assertEquals(a.iban, la.iban);
        Assertions.assertEquals(a.contactName, la.contactName);
        Assertions.assertEquals("AT", loaded.get(2).country);
        Assertions.assertNull(loaded.get(2).street);

        // Roles
        Assertions.assertTrue(la.hasRole(Role.SELLER));
        Assertions.assertFalse(la.hasRole(Role.BUYER));
        Assertions.assertFalse(loaded.get(1).hasRole(Role.SELLER));
        Assertions.assertTrue(loaded.get(1).hasRole(Role.BUYER));
        Assertions.assertTrue(loaded.get(2).hasRole(Role.SELLER) && loaded.get(2).hasRole(Role.BUYER),
                "new entries are offered in both roles");
    }

    private static Party party(String name, String label, String street, String city) {
        Party p = new Party();
        p.name = name;
        p.label = label;
        p.street = street;
        p.city = city;
        return p;
    }

    @Test
    void bestMatch() {
        Party berlin = party("ACME", "Berlin", "Main St 1", "Berlin");
        Party munich = party("ACME", "Munich", "Side St 2", "Munich");
        Party other = party("Other", null, "Main St 1", "Berlin");
        List<Party> all = List.of(other, berlin, munich);

        Assertions.assertSame(munich, Party.findBestMatch(all, party("acme ", null, "Side St 2", null), null));
        // An edited field still finds the version with the most equal values.
        Assertions.assertSame(munich, Party.findBestMatch(all, party("ACME", null, "Changed", "Munich"), null));
        Assertions.assertSame(berlin, Party.findBestMatch(all, party("ACME", null, "Main St 1", "Berlin"), null));
        Assertions.assertNull(Party.findBestMatch(all, party("Unknown", null, "Main St 1", "Berlin"), null));
        Assertions.assertNull(Party.findBestMatch(all, party(" ", null, null, null), null));

        // No equal values: the first one, unless the role decides.
        Assertions.assertSame(berlin, Party.findBestMatch(all, party("ACME", null, null, null), Role.SELLER));
        munich.asBuyer = true;
        berlin.asBuyer = false;
        Assertions.assertSame(munich, Party.findBestMatch(all, party("ACME", null, null, null), Role.BUYER));

        // Fewer conflicts win at an equal count.
        Party a = party("Z", "a", "S", "C1");
        Party b = party("Z", "b", "S", null);
        Assertions.assertSame(b, Party.findBestMatch(List.of(a, b), party("Z", null, "S", "C2"), null));

        Party iban = party("I", null, null, null);
        iban.iban = "DE02 1203 0000 0000 2020 51";
        Party probe = party("I", null, null, null);
        probe.iban = "de02120300000000202051";
        Assertions.assertSame(iban, Party.findBestMatch(List.of(party("I", "x", "S", null), iban), probe, null));
    }
}
