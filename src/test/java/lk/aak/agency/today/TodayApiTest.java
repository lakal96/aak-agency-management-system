package lk.aak.agency.today;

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
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The Today page: Refresh only queues read-only readings, the board says what Connect Plus shows done, and every thing that does not agree becomes a warning. */
@SpringBootTest(properties = "app.connector.token=test-connector-token-0123456789-abcdef")
@AutoConfigureMockMvc
@Transactional
class TodayApiTest {

    private static final String CT = "test-connector-token-0123456789-abcdef";
    private static final String AV3 = "MAKOLARTM-AV3", AV4 = "MAKOLARTM-AV4";

    @Autowired private MockMvc mvc;
    @Autowired private SystemUserRepository users;
    @Autowired private PasswordEncoder encoder;
    @Autowired private JwtService jwt;

    @AfterEach
    void clock() { BusinessTime.resetClock(); }

    private String token(String role) {
        SystemUser u = users.save(new SystemUser("td_" + UUID.randomUUID().toString().substring(0, 8), encoder.encode("password1"), "Test User", role, true));
        return "Bearer " + jwt.generateAccessToken(u.getUsername(), u.getRole());
    }

    private ResultActions board(String auth) throws Exception { return mvc.perform(get("/api/v1/today").header("Authorization", auth)); }

    private void flags(LocalDate day, boolean dayEnd, String json) throws Exception {
        mvc.perform(post("/api/v1/connector/day-flags").header("X-Connector-Token", CT).contentType(MediaType.APPLICATION_JSON)
                .content("{\"forDate\":\"" + day + "\",\"dayEnd\":" + dayEnd + ",\"vehicles\":[" + json + "]}")).andExpect(status().isOk());
    }

    private static String v(String code, boolean l, boolean r, boolean u, boolean rd) {
        return "{\"vehicle\":\"" + code + "\",\"loading\":" + l + ",\"reservation\":" + r + ",\"unloading\":" + u + ",\"rdSales\":" + rd + "}";
    }

    private void importDraft(String vehicle, int packs, String ref) throws Exception {
        mvc.perform(post("/api/v1/connector/load-requests/import").header("X-Connector-Token", CT).contentType(MediaType.APPLICATION_JSON)
                .content("{\"vehicle\":\"" + vehicle + "\",\"forDate\":\"" + BusinessTime.today() + "\",\"requestedBy\":\"Test\",\"sourceRef\":\"" + ref + "\",\"source\":\"presales\",\"lines\":[{\"productName\":\"A MRP 10.00\",\"asked\":" + packs + ",\"onLorry\":0,\"price\":9.0}]}"))
                .andExpect(status().isOk());
    }

    @Test
    void onlyOwnerAndOfficeSeeTheBoardAndTheConnectorNeedsItsToken() throws Exception {
        board(token("OFFICE")).andExpect(status().isOk());
        board(token("ADMIN")).andExpect(status().isOk());
        board(token("SALES_REP")).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/today")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/today/refresh").header("Authorization", token("SALES_REP"))).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/connector/read-tasks/next")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/connector/read-tasks/next").header("X-Connector-Token", "wrong-token-wrong-token-wrong")).andExpect(status().isUnauthorized());
    }

    @Test
    void refreshQueuesThreeReadingsOnceAndTheConnectorTakesThemOneAtATime() throws Exception {
        String a = token("OFFICE");
        mvc.perform(post("/api/v1/today/refresh").header("Authorization", a).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.refreshing").value(true)).andExpect(jsonPath("$.tasks.length()").value(3));
        mvc.perform(post("/api/v1/today/refresh").header("Authorization", a).contentType(MediaType.APPLICATION_JSON).content("{}"))     // pressing it twice adds nothing
                .andExpect(jsonPath("$.tasks.length()").value(3));
        // the oldest first, and nothing more while one is running
        mvc.perform(post("/api/v1/connector/read-tasks/next").header("X-Connector-Token", CT)).andExpect(status().isOk()).andExpect(jsonPath("$.kind").value("MONTH_END"));
        mvc.perform(post("/api/v1/connector/read-tasks/next").header("X-Connector-Token", CT)).andExpect(status().isNoContent());
        var tasks = board(a).andReturn().getResponse().getContentAsString();
        long id = Long.parseLong(tasks.replaceAll(".*\"id\":(\\d+),\"kind\":\"MONTH_END\".*", "$1"));
        mvc.perform(post("/api/v1/connector/read-tasks/" + id + "/done").header("X-Connector-Token", CT).contentType(MediaType.APPLICATION_JSON).content("{\"note\":\"read 5 lorries\"}")).andExpect(status().isNoContent());
        mvc.perform(post("/api/v1/connector/read-tasks/next").header("X-Connector-Token", CT)).andExpect(status().isOk()).andExpect(jsonPath("$.kind").value("LORRY_STOCK"));
        // a finished reading cannot be finished again
        mvc.perform(post("/api/v1/connector/read-tasks/" + id + "/done").header("X-Connector-Token", CT).contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isBadRequest());
    }

    @Test
    void aReadingNobodyPickedUpIsMarkedFailedSoItNeverLooksLikeItIsStillComing() throws Exception {
        String a = token("OFFICE");
        mvc.perform(post("/api/v1/today/refresh").header("Authorization", a).contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isOk());
        BusinessTime.setClockForTesting(Clock.fixed(Instant.now().plusSeconds(45 * 60), BusinessTime.ZONE));
        board(a).andExpect(jsonPath("$.refreshing").value(false)).andExpect(jsonPath("$.tasks[0].status").value("FAILED"))
                .andExpect(jsonPath("$.warnings[?(@.code=='READ_FAILED')]").exists());
    }

    @Test
    void withoutAMonthEndReadingTheBoardSaysSoAndAfterwardsShowsWhatIsDone() throws Exception {
        String a = token("OFFICE");
        board(a).andExpect(jsonPath("$.warnings[?(@.code=='NO_MONTH_END')]").exists()).andExpect(jsonPath("$.lorries[0].today.read").value(false));
        LocalDate d = BusinessTime.today();
        flags(d, false, v(AV4, true, false, false, false) + "," + v(AV3, false, true, false, false));
        board(a).andExpect(jsonPath("$.warnings[?(@.code=='NO_MONTH_END')]").doesNotExist())
                .andExpect(jsonPath("$.lorries[?(@.vehicle=='MAKOLARTM-AV4')].today.loading").value(true))
                .andExpect(jsonPath("$.lorries[?(@.vehicle=='MAKOLARTM-AV3')].today.loading").value(false))
                .andExpect(jsonPath("$.lorries[?(@.vehicle=='MAKOLARTM-AV3')].today.reservation").value(true));
    }

    @Test
    void anOpenPreviousDayIsAWarningAndAClosedOneIsNot() throws Exception {
        String a = token("OFFICE");
        LocalDate d = BusinessTime.today(), p = d.minusDays(1);
        flags(d, false, v(AV4, true, false, false, false));
        flags(p, false, v(AV4, true, false, true, false));            // unloaded, but RD sales and Day End not done
        board(a).andExpect(jsonPath("$.warnings[?(@.code=='PREVIOUS_OPEN')].text").value(org.hamcrest.Matchers.hasItem(org.hamcrest.Matchers.containsString("RD sales"))));
        flags(p, true, v(AV4, true, false, true, true));              // now closed
        board(a).andExpect(jsonPath("$.warnings[?(@.code=='PREVIOUS_OPEN')]").doesNotExist());
    }

    @Test
    void loadingAlreadyDoneInConnectPlusStopsTheDraftFromLookingNormal() throws Exception {
        String a = token("OFFICE");
        importDraft(AV3, 4018, "ps-1");
        LocalDate d = BusinessTime.today();
        flags(d, false, v(AV3, false, false, false, false));
        board(a).andExpect(jsonPath("$.warnings[?(@.code=='ALREADY_LOADED')]").doesNotExist());
        flags(d, false, v(AV3, true, false, false, false));            // somebody loaded it by hand
        board(a).andExpect(jsonPath("$.warnings[?(@.code=='ALREADY_LOADED' && @.vehicle=='MAKOLARTM-AV3')]").exists())
                .andExpect(jsonPath("$.lorries[?(@.vehicle=='MAKOLARTM-AV3')].requestPacks").value(4018));
    }

    @Test
    void stockOnTheLorryThatAlreadyCoversTheListIsCaught() throws Exception {
        String a = token("OFFICE");
        importDraft(AV3, 4018, "ps-2");
        String snap = "{\"scope\":\"" + AV3 + "\",\"asOfDate\":\"" + BusinessTime.today() + "\",\"sourceScreen\":\"Loading screen opening balance\",\"totalPacks\":%d,\"lines\":[{\"productName\":\"A MRP 10.00\",\"packs\":%d,\"sellingPrice\":9.0}]}";
        mvc.perform(post("/api/v1/connector/snapshots").header("X-Connector-Token", CT).contentType(MediaType.APPLICATION_JSON).content(String.format(snap, 1804, 1804))).andExpect(status().isOk());
        board(a).andExpect(jsonPath("$.warnings[?(@.code=='STOCK_COVERS_LIST')]").doesNotExist()).andExpect(jsonPath("$.lorries[?(@.vehicle=='MAKOLARTM-AV3')].openingPacks").value(1804));
        mvc.perform(post("/api/v1/connector/snapshots").header("X-Connector-Token", CT).contentType(MediaType.APPLICATION_JSON).content(String.format(snap, 5822, 5822))).andExpect(status().isOk());
        board(a).andExpect(jsonPath("$.warnings[?(@.code=='STOCK_COVERS_LIST' && @.vehicle=='MAKOLARTM-AV3')]").exists());
    }

    @Test
    void readingAnotherDaysStockDoesNotHideTodaysStock() throws Exception {
        String a = token("OFFICE");
        importDraft(AV3, 4018, "ps-3");
        String snap = "{\"scope\":\"" + AV3 + "\",\"asOfDate\":\"%s\",\"sourceScreen\":\"Loading screen opening balance\",\"totalPacks\":%d,\"lines\":[{\"productName\":\"A MRP 10.00\",\"packs\":%d,\"sellingPrice\":9.0}]}";
        mvc.perform(post("/api/v1/connector/snapshots").header("X-Connector-Token", CT).contentType(MediaType.APPLICATION_JSON).content(String.format(snap, BusinessTime.today(), 5822, 5822))).andExpect(status().isOk());
        mvc.perform(post("/api/v1/connector/snapshots").header("X-Connector-Token", CT).contentType(MediaType.APPLICATION_JSON).content(String.format(snap, BusinessTime.today().minusDays(1), 7456, 7456))).andExpect(status().isOk());   // read later, for yesterday
        board(a).andExpect(jsonPath("$.warnings[?(@.code=='STOCK_COVERS_LIST' && @.vehicle=='MAKOLARTM-AV3')]").exists()).andExpect(jsonPath("$.lorries[?(@.vehicle=='MAKOLARTM-AV3')].openingPacks").value(5822));
    }

    @Test
    void aDayOutsideTheLastThreeDaysAndTheNextTwoIsRefused() throws Exception {
        String a = token("OFFICE");
        mvc.perform(get("/api/v1/today").param("date", BusinessTime.today().minusDays(10).toString()).header("Authorization", a)).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/today").param("date", BusinessTime.today().plusDays(1).toString()).header("Authorization", a)).andExpect(status().isOk());
    }
}
