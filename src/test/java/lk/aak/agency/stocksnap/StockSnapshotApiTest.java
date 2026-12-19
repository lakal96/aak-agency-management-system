package lk.aak.agency.stocksnap;

import lk.aak.agency.model.SystemUser;
import lk.aak.agency.repository.SystemUserRepository;
import lk.aak.agency.security.jwt.JwtService;
import lk.aak.agency.util.BusinessTime;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** AAK's own copy of Connect Plus stock: what the connector may hand in, what the owner sees, and the reading check that keeps a wrong reading out. */
@SpringBootTest(properties = "app.connector.token=test-connector-token-0123456789-abcdef")
@AutoConfigureMockMvc
@Transactional
class StockSnapshotApiTest {

    private static final String CT = "test-connector-token-0123456789-abcdef";

    @Autowired private MockMvc mvc;
    @Autowired private SystemUserRepository users;
    @Autowired private PasswordEncoder encoder;
    @Autowired private JwtService jwt;

    @AfterEach
    void clock() { BusinessTime.resetClock(); }

    private String token(String role) {
        SystemUser u = users.save(new SystemUser("st_" + UUID.randomUUID().toString().substring(0, 8), encoder.encode("password1"), "Test User", role, true));
        return "Bearer " + jwt.generateAccessToken(u.getUsername(), u.getRole());
    }

    private String body(String scope, long total, String... lines) {
        return "{\"scope\":\"" + scope + "\",\"asOfDate\":\"" + BusinessTime.today() + "\",\"sourceScreen\":\"Stock Balance Report\",\"totalPacks\":" + total + ",\"lines\":[" + String.join(",", lines) + "]}";
    }

    private static String line(String name, long packs, double price) { return "{\"productName\":\"" + name + "\",\"packs\":" + packs + ",\"sellingPrice\":" + price + "}"; }

    private MvcResult hand(String json, int expected) throws Exception {
        return mvc.perform(post("/api/v1/connector/snapshots").header("X-Connector-Token", CT).contentType(MediaType.APPLICATION_JSON).content(json)).andExpect(status().is(expected)).andReturn();
    }

    @Test
    void theConnectorNeedsTheSecretTokenAndTheOwnerPageNeedsOwnerOrOffice() throws Exception {
        String ok = body("MAIN_STORES", 10, line("A MRP 10.00", 10, 9));
        mvc.perform(post("/api/v1/connector/snapshots").contentType(MediaType.APPLICATION_JSON).content(ok)).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/connector/snapshots").header("X-Connector-Token", "wrong-token-wrong-token-wrong").contentType(MediaType.APPLICATION_JSON).content(ok)).andExpect(status().isUnauthorized());
        hand(ok, 200);
        mvc.perform(get("/api/v1/stock/overview").header("Authorization", token("OFFICE"))).andExpect(status().isOk());
        mvc.perform(get("/api/v1/stock/overview").header("Authorization", token("ADMIN"))).andExpect(status().isOk());
        mvc.perform(get("/api/v1/stock/overview").header("Authorization", token("SALES_REP"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/stock/overview")).andExpect(status().isUnauthorized());
    }

    @Test
    void aGoodReadingIsTheLatestAndRemembersHowFarItMovedFromTheLastOne() throws Exception {
        String a = token("OFFICE");
        hand(body("MAIN_STORES", 150, line("A MRP 10.00", 100, 9), line("B MRP 20.00", 50, 18)), 200);
        hand(body("MAIN_STORES", 120, line("A MRP 10.00", 80, 9), line("B MRP 20.00", 40, 18)), 200);
        mvc.perform(get("/api/v1/stock/overview").header("Authorization", a))
                .andExpect(jsonPath("$.scopes[0].scope").value("MAIN_STORES"))
                .andExpect(jsonPath("$.scopes[0].latest.totalPacks").value(120))
                .andExpect(jsonPath("$.scopes[0].latest.deltaPacks").value(-30))
                .andExpect(jsonPath("$.scopes[0].latest.totalSelling").value(80 * 9 + 40 * 18))
                .andExpect(jsonPath("$.scopes[0].latest.stale").value(false))
                .andExpect(jsonPath("$.scopes[1].latest").doesNotExist());     // no reading of a lorry yet
    }

    @Test
    void aReadingThatDoesNotAddUpIsKeptButNeverUsedAndLandsOnTheNeedsALookList() throws Exception {
        String a = token("OFFICE");
        hand(body("MAKOLARTM-A", 100, line("A MRP 10.00", 100, 9)), 200);
        hand(body("MAKOLARTM-A", 500, line("A MRP 10.00", 90, 9)), 200);        // screen says 500, the lines say 90
        mvc.perform(get("/api/v1/stock/overview").header("Authorization", a))
                .andExpect(jsonPath("$.scopes[?(@.scope=='MAKOLARTM-A')].latest.totalPacks").value(100))   // the good one is still the latest
                .andExpect(jsonPath("$.scopes[?(@.scope=='MAKOLARTM-A')].latestStatus").value("PARTIAL"))
                .andExpect(jsonPath("$.openDifferences").value(1));
        mvc.perform(get("/api/v1/stock/differences").header("Authorization", a)).andExpect(jsonPath("$[0].kind").value("READING")).andExpect(jsonPath("$[0].expected").value("500")).andExpect(jsonPath("$[0].found").value("90"));
    }

    @Test
    void aDifferenceStaysOpenUntilAPersonExplainsIt() throws Exception {
        String a = token("OFFICE");
        hand(body("MAIN_STORES", 7, line("A MRP 10.00", 5, 9)), 200);
        String id = mvc.perform(get("/api/v1/stock/differences").header("Authorization", a)).andReturn().getResponse().getContentAsString().replaceAll(".*\"id\":(\\d+).*", "$1");
        mvc.perform(post("/api/v1/stock/differences/" + id + "/close").header("Authorization", a).contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"EXPLAINED\",\"explanation\":\"\"}")).andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/stock/differences/" + id + "/close").header("Authorization", a).contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"OPEN\",\"explanation\":\"fine\"}")).andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/stock/differences/" + id + "/close").header("Authorization", a).contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"EXPLAINED\",\"explanation\":\"Screen total was read before it refreshed\"}")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("EXPLAINED")).andExpect(jsonPath("$.explainedBy").exists());
        mvc.perform(post("/api/v1/stock/differences/" + id + "/close").header("Authorization", a).contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"FIXED\",\"explanation\":\"again\"}")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/stock/differences").header("Authorization", a)).andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get("/api/v1/stock/differences?open=false").header("Authorization", a)).andExpect(jsonPath("$[0].status").value("EXPLAINED"));
    }

    @Test
    void aReadingOlderThanSixHoursIsShownAsStale() throws Exception {
        String a = token("OFFICE");
        hand(body("MAIN_STORES", 10, line("A MRP 10.00", 10, 9)), 200);
        BusinessTime.setClockForTesting(Clock.fixed(Instant.now().plusSeconds(7 * 3600), ZoneOffset.UTC));
        mvc.perform(get("/api/v1/stock/overview").header("Authorization", a)).andExpect(jsonPath("$.scopes[0].latest.stale").value(true)).andExpect(jsonPath("$.scopes[0].latest.ageMinutes").value(org.hamcrest.Matchers.greaterThanOrEqualTo(420)));
    }

    @Test
    void badReadingsAreRefused() throws Exception {
        hand(body("SOMEWHERE", 10, line("A", 10, 9)), 400);
        hand(body("MAIN_STORES", 10), 400);                                                              // no lines
        hand(body("MAIN_STORES", -1, line("A", 10, 9)), 400);
        hand(body("MAIN_STORES", 10, line("A", -10, 9)), 400);
        hand(body("MAIN_STORES", 10, line("", 10, 9)), 400);
        hand(body("MAIN_STORES", 10, line("A", 10, -9)), 400);
        hand(body("MAIN_STORES", 10, line("A", 10, 9)).replace(BusinessTime.today().toString(), BusinessTime.today().plusDays(5).toString()), 400);   // from the future
        hand(body("MAIN_STORES", 10, line("A", 10, 9)).replace("\"sourceScreen\":\"Stock Balance Report\"", "\"sourceScreen\":\"\""), 400);
    }

    @Test
    void monthEndFlagsAreKeptPerDayAndLorryAndTheLatestReadingReplacesTheEarlierOne() throws Exception {
        String a = token("OFFICE"), day = BusinessTime.today().toString();
        String first = "{\"forDate\":\"" + day + "\",\"dayEnd\":false,\"vehicles\":[{\"vehicle\":\"MAKOLARTM-A\",\"loading\":true,\"reservation\":false,\"unloading\":false,\"rdSales\":false}]}";
        String second = first.replace("\"reservation\":false", "\"reservation\":true");
        for (String b : new String[]{first, second})
            mvc.perform(post("/api/v1/connector/day-flags").header("X-Connector-Token", CT).contentType(MediaType.APPLICATION_JSON).content(b)).andExpect(status().isOk()).andExpect(jsonPath("$.saved").value(1));
        mvc.perform(get("/api/v1/stock/days").header("Authorization", a)).andExpect(jsonPath("$.length()").value(1)).andExpect(jsonPath("$[0].reservation").value(true)).andExpect(jsonPath("$[0].loading").value(true));
        mvc.perform(post("/api/v1/connector/day-flags").header("X-Connector-Token", CT).contentType(MediaType.APPLICATION_JSON).content(first.replace("MAKOLARTM-A", "SOMEWHERE"))).andExpect(status().isBadRequest());
    }

    @Test
    void aSingleReadingCanBeOpenedWithItsLines() throws Exception {
        String a = token("OFFICE");
        MvcResult r = hand(body("MAIN_STORES", 15, line("A MRP 10.00", 10, 9), line("B MRP 20.00", 5, 18)), 200);
        String id = r.getResponse().getContentAsString().replaceAll("^\\{\"id\":(\\d+).*", "$1");
        assertTrue(Long.parseLong(id) > 0);
        mvc.perform(get("/api/v1/stock/snapshots/" + id).header("Authorization", a)).andExpect(jsonPath("$.lines.length()").value(2)).andExpect(jsonPath("$.status").value("OK"));
        mvc.perform(get("/api/v1/stock/history?scope=MAIN_STORES").header("Authorization", a)).andExpect(jsonPath("$.length()").value(1));
        mvc.perform(get("/api/v1/stock/history?scope=NOWHERE").header("Authorization", a)).andExpect(status().isBadRequest());
    }
}
