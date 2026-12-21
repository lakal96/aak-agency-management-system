package lk.aak.agency.connector;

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
import java.time.LocalDate;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Load requests and the connector, through the API: who may do what, and the whole path from the rep's request to "saved" with a made-up connector. */
@SpringBootTest(properties = "app.connector.token=test-connector-token-0123456789-abcdef")
@AutoConfigureMockMvc
@Transactional
class LoadRequestApiTest {

    private static final String VAN = "MAKOLARTM-AV4";
    private static final String CT = "test-connector-token-0123456789-abcdef";

    @Autowired private MockMvc mvc;
    @Autowired private SystemUserRepository users;
    @Autowired private PasswordEncoder encoder;
    @Autowired private JwtService jwt;

    @AfterEach
    void clock() { BusinessTime.resetClock(); }

    private String token(String role) {
        SystemUser u = users.save(new SystemUser("lr_" + UUID.randomUUID().toString().substring(0, 8), encoder.encode("password1"), "Test User", role, true));
        return "Bearer " + jwt.generateAccessToken(u.getUsername(), u.getRole());
    }

    private static LocalDate tomorrow() { return BusinessTime.today().plusDays(1); }

    private String importBody(String ref) {
        return "{\"vehicle\":\"" + VAN + "\",\"forDate\":\"" + tomorrow() + "\",\"requestedBy\":\"Menura\",\"sourceRef\":\"" + ref + "\",\"lines\":["
                + "{\"productName\":\"ALPHA 50G MRP 50.00\",\"asked\":72,\"onLorry\":null},{\"productName\":\"BETA 100G MRP 100.00\",\"asked\":24,\"onLorry\":3}]}";
    }

    private long importRequest(String ref) throws Exception {
        MvcResult r = mvc.perform(post("/api/v1/connector/load-requests/import").header("X-Connector-Token", CT).contentType(MediaType.APPLICATION_JSON).content(importBody(ref)))
                .andExpect(status().isOk()).andReturn();
        return Long.parseLong(r.getResponse().getContentAsString().replaceAll(".*\"id\":(\\d+).*", "$1"));
    }

    private void people(String method, String url, String auth, String body, int expected) throws Exception {
        var b = switch (method) { case "GET" -> get(url); case "PUT" -> put(url); default -> post(url); };
        b.header("Authorization", auth);
        if (body != null) b.contentType(MediaType.APPLICATION_JSON).content(body);
        mvc.perform(b).andExpect(status().is(expected));
    }

    private String jobId(long id, String auth) throws Exception {
        MvcResult r = mvc.perform(get("/api/v1/load-requests/" + id).header("Authorization", auth)).andExpect(status().isOk()).andReturn();
        return r.getResponse().getContentAsString().replaceAll(".*\"job\":\\{\"id\":(\\d+).*", "$1");
    }

    private String next() throws Exception {
        return mvc.perform(post("/api/v1/connector/jobs/next").header("X-Connector-Token", CT).contentType(MediaType.APPLICATION_JSON).content("{\"signedIn\":true,\"note\":\"test\"}"))
                .andReturn().getResponse().getContentAsString();
    }

    private void prepared(String job, boolean ok) throws Exception {
        mvc.perform(post("/api/v1/connector/jobs/" + job + "/prepared").header("X-Connector-Token", CT).contentType(MediaType.APPLICATION_JSON)
                .content("{\"ok\":" + ok + ",\"issues\":" + (ok ? "[]" : "[\"differs\"]") + ",\"warnings\":[],\"plan\":{\"lines\":[[\"ALPHA 50G MRP 50.00\",72],[\"BETA 100G MRP 100.00\",24]],\"packs\":96,\"amount\":6000},\"fingerprint\":\"abc\"}"))
                .andExpect(status().isNoContent());
    }

    // ---------------------------------------------------------------- who may do what

    @Test
    void connectorAddressesNeedTheSecretTokenAndPeopleAddressesNeedOwnerOrOffice() throws Exception {
        mvc.perform(post("/api/v1/connector/jobs/next")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/connector/jobs/next").header("X-Connector-Token", "wrong-token-wrong-token-wrong")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/connector/jobs/next").header("X-Connector-Token", CT)).andExpect(status().isNoContent());
        people("GET", "/api/v1/load-requests", token("OFFICE"), null, 200);
        people("GET", "/api/v1/load-requests", token("ADMIN"), null, 200);
        people("GET", "/api/v1/load-requests", token("SALES_REP"), null, 403);
        people("GET", "/api/v1/load-requests", token("DRIVER"), null, 403);
        mvc.perform(get("/api/v1/load-requests")).andExpect(status().isUnauthorized());
    }

    // ---------------------------------------------------------------- the whole path

    @Test
    void fromTheRepsRequestToSavedWithAnotherPersonPressingSave() throws Exception {
        String checker = token("OFFICE"), second = token("OFFICE");
        long id = importRequest("9");
        mvc.perform(get("/api/v1/load-requests/" + id).header("Authorization", checker)).andExpect(jsonPath("$.status").value("NEW")).andExpect(jsonPath("$.packs").value(96))
                .andExpect(jsonPath("$.lines.length()").value(2)).andExpect(jsonPath("$.lines[0].onLorry").doesNotExist());
        people("POST", "/api/v1/load-requests/" + id + "/prepare", checker, null, 400);      // not approved yet
        people("POST", "/api/v1/load-requests/" + id + "/approve", checker, null, 200);
        people("POST", "/api/v1/load-requests/" + id + "/prepare", checker, null, 200);
        assertTrue(next().contains("\"action\":\"PREPARE\""));
        assertEquals("", next());                                                           // one piece of work at a time
        String job = jobId(id, checker);
        mvc.perform(get("/api/v1/load-requests/" + id).header("Authorization", checker)).andExpect(jsonPath("$.job.status").value("PREPARING"));
        prepared(job, true);
        mvc.perform(get("/api/v1/load-requests/" + id).header("Authorization", checker)).andExpect(jsonPath("$.job.status").value("READY"))
                .andExpect(jsonPath("$.job.canApplyBy").value(false)).andExpect(jsonPath("$.job.plan.packs").value(96));
        mvc.perform(get("/api/v1/load-requests/" + id).header("Authorization", second)).andExpect(jsonPath("$.job.canApplyBy").value(true));
        people("POST", "/api/v1/load-requests/" + id + "/apply", checker, "{\"jobId\":" + job + "}", 400);   // the approver cannot save it
        assertEquals("", next());                                                           // nothing to do until someone presses Save
        people("POST", "/api/v1/load-requests/" + id + "/apply", second, "{\"jobId\":" + job + "}", 200);
        String work = next();
        assertTrue(work.contains("\"action\":\"APPLY\"") && work.contains("ALPHA 50G MRP 50.00"), work);
        mvc.perform(post("/api/v1/connector/jobs/" + job + "/applied").header("X-Connector-Token", CT).contentType(MediaType.APPLICATION_JSON)
                .content("{\"ok\":true,\"verified\":true,\"unsure\":false,\"result\":{}}")).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/load-requests/" + id).header("Authorization", second)).andExpect(jsonPath("$.status").value("SAVED")).andExpect(jsonPath("$.job.status").value("SAVED"))
                .andExpect(jsonPath("$.job.appliedBy").exists());
        people("POST", "/api/v1/load-requests/" + id + "/reopen", second, null, 400);      // a saved load cannot be reopened
    }

    // ---------------------------------------------------------------- fit to Main Stores stock

    private void preparedWithIssues(String job, String issuesJson) throws Exception {
        mvc.perform(post("/api/v1/connector/jobs/" + job + "/prepared").header("X-Connector-Token", CT).contentType(MediaType.APPLICATION_JSON)
                .content("{\"ok\":false,\"issues\":" + issuesJson + ",\"warnings\":[],\"plan\":{\"lines\":[],\"packs\":0,\"amount\":0},\"fingerprint\":\"abc\"}")).andExpect(status().isNoContent());
    }

    @Test
    void fitToStockLowersOnlyTheShortLinesToWhatTheStoreHasWithdrawsTheApprovalAndKeepsTheShortfall() throws Exception {
        String checker = token("OFFICE");
        long id = importRequest("11");
        people("POST", "/api/v1/load-requests/" + id + "/fit-to-stock", checker, null, 400);              // nothing was read yet
        people("POST", "/api/v1/load-requests/" + id + "/approve", checker, null, 200);
        people("POST", "/api/v1/load-requests/" + id + "/prepare", checker, null, 200);
        next();
        String job = jobId(id, checker);
        preparedWithIssues(job, "[\"ALPHA 50G MRP 50.00: loads 72 but Main Stores has only 30\",\"BETA 100G MRP 100.00: loads 24 but Main Stores has only 0\"]");
        mvc.perform(get("/api/v1/load-requests/" + id).header("Authorization", checker)).andExpect(jsonPath("$.job.status").value("BLOCKED"));

        mvc.perform(post("/api/v1/load-requests/" + id + "/fit-to-stock").header("Authorization", checker)).andExpect(status().isOk())
                .andExpect(jsonPath("$.lowered.length()").value(2))
                .andExpect(jsonPath("$.lowered[0].productName").value("ALPHA 50G MRP 50.00")).andExpect(jsonPath("$.lowered[0].was").value(72)).andExpect(jsonPath("$.lowered[0].now").value(30)).andExpect(jsonPath("$.lowered[0].notLoaded").value(42))
                .andExpect(jsonPath("$.lowered[1].now").value(0)).andExpect(jsonPath("$.lowered[1].notLoaded").value(24))
                .andExpect(jsonPath("$.request.status").value("NEW")).andExpect(jsonPath("$.request.packs").value(30));
        // the asked quantity is never changed, only what will be loaded
        mvc.perform(get("/api/v1/load-requests/" + id).header("Authorization", checker)).andExpect(jsonPath("$.lines[0].asked").value(72)).andExpect(jsonPath("$.lines[0].approved").value(30));
        // pressing it again changes nothing more; it can be read, approved and prepared again
        mvc.perform(post("/api/v1/load-requests/" + id + "/fit-to-stock").header("Authorization", checker)).andExpect(status().isOk()).andExpect(jsonPath("$.lowered.length()").value(0));
        people("POST", "/api/v1/load-requests/" + id + "/approve", checker, null, 200);
        people("POST", "/api/v1/load-requests/" + id + "/prepare", checker, null, 200);
        people("POST", "/api/v1/load-requests/" + id + "/fit-to-stock", token("SALES_REP"), null, 403);
    }

    @Test
    void fitToStockRefusesWhenTheLastReadingHadADifferentProblem() throws Exception {
        String checker = token("OFFICE");
        long id = importRequest("12");
        people("POST", "/api/v1/load-requests/" + id + "/approve", checker, null, 200);
        people("POST", "/api/v1/load-requests/" + id + "/prepare", checker, null, 200);
        next();
        String job = jobId(id, checker);
        preparedWithIssues(job, "[\"date on screen is 01-01-2020, expected something else\"]");
        people("POST", "/api/v1/load-requests/" + id + "/fit-to-stock", checker, null, 400);
    }

    @Test
    void fitToStockRefusesASavedLoad() throws Exception {
        String checker = token("OFFICE"), second = token("OFFICE");
        long saved = importRequest("13");
        people("POST", "/api/v1/load-requests/" + saved + "/approve", checker, null, 200);
        people("POST", "/api/v1/load-requests/" + saved + "/prepare", checker, null, 200);
        next();
        String j2 = jobId(saved, checker);
        prepared(j2, true);
        people("POST", "/api/v1/load-requests/" + saved + "/apply", second, "{\"jobId\":" + j2 + "}", 200);
        next();
        mvc.perform(post("/api/v1/connector/jobs/" + j2 + "/applied").header("X-Connector-Token", CT).contentType(MediaType.APPLICATION_JSON)
                .content("{\"ok\":true,\"verified\":true,\"unsure\":false,\"result\":{}}")).andExpect(status().isNoContent());
        people("POST", "/api/v1/load-requests/" + saved + "/fit-to-stock", checker, null, 400);
    }

    @Test
    void theOwnerMayPressSaveOnALoadTheOwnerApprovedAndItIsFlagged() throws Exception {
        String owner = token("ADMIN");
        long id = importRequest("10");
        people("POST", "/api/v1/load-requests/" + id + "/approve", owner, null, 200);
        people("POST", "/api/v1/load-requests/" + id + "/prepare", owner, null, 200);
        next();
        String job = jobId(id, owner);
        prepared(job, true);
        people("POST", "/api/v1/load-requests/" + id + "/apply", owner, "{\"jobId\":" + job + "}", 200);
        mvc.perform(get("/api/v1/load-requests/" + id).header("Authorization", owner)).andExpect(jsonPath("$.job.override").exists());
    }

    // ---------------------------------------------------------------- the safety rules

    @Test
    void aBlockedPreparationCannotBeSavedAndAChangedApprovalCancelsIt() throws Exception {
        String a = token("OFFICE"), b = token("OFFICE");
        long id = importRequest("11");
        people("POST", "/api/v1/load-requests/" + id + "/approve", a, null, 200);
        people("POST", "/api/v1/load-requests/" + id + "/prepare", a, null, 200);
        next();
        String job = jobId(id, a);
        prepared(job, false);
        mvc.perform(get("/api/v1/load-requests/" + id).header("Authorization", a)).andExpect(jsonPath("$.job.status").value("BLOCKED")).andExpect(jsonPath("$.job.canApplyBy").value(false));
        people("POST", "/api/v1/load-requests/" + id + "/apply", b, "{\"jobId\":" + job + "}", 400);
        // re-open, change a quantity, approve again: the old preparation is gone and a new one is needed
        people("POST", "/api/v1/load-requests/" + id + "/reopen", a, null, 200);
        mvc.perform(get("/api/v1/load-requests/" + id).header("Authorization", a)).andExpect(jsonPath("$.job.status").value("CANCELLED"));
        String line1 = mvc.perform(get("/api/v1/load-requests/" + id).header("Authorization", a)).andReturn().getResponse().getContentAsString().replaceAll(".*\"lines\":\\[\\{\"id\":(\\d+).*", "$1");
        people("PUT", "/api/v1/load-requests/" + id + "/lines", a, "{\"lines\":[{\"id\":" + line1 + ",\"approved\":60}]}", 200);
        people("POST", "/api/v1/load-requests/" + id + "/approve", a, null, 200);
        people("PUT", "/api/v1/load-requests/" + id + "/lines", a, "{\"lines\":[{\"id\":" + line1 + ",\"approved\":61}]}", 400);   // not while approved
        mvc.perform(get("/api/v1/load-requests/" + id).header("Authorization", a)).andExpect(jsonPath("$.packs").value(84));
    }

    @Test
    void aPreparationIsOnlyGoodForThirtyMinutes() throws Exception {
        String a = token("OFFICE"), b = token("OFFICE");
        long id = importRequest("12");
        people("POST", "/api/v1/load-requests/" + id + "/approve", a, null, 200);
        people("POST", "/api/v1/load-requests/" + id + "/prepare", a, null, 200);
        next();
        String job = jobId(id, a);
        prepared(job, true);
        BusinessTime.setClockForTesting(Clock.fixed(Instant.now().plusSeconds(31 * 60), java.time.ZoneOffset.UTC));
        people("POST", "/api/v1/load-requests/" + id + "/apply", b, "{\"jobId\":" + job + "}", 400);
        mvc.perform(get("/api/v1/load-requests/" + id).header("Authorization", a)).andExpect(jsonPath("$.job.status").value("CANCELLED"));
    }

    @Test
    void aConnectorThatDiesWhileSavingLeavesAnUnsureFailure() throws Exception {
        String a = token("OFFICE"), b = token("OFFICE");
        long id = importRequest("13");
        people("POST", "/api/v1/load-requests/" + id + "/approve", a, null, 200);
        people("POST", "/api/v1/load-requests/" + id + "/prepare", a, null, 200);
        next();
        String job = jobId(id, a);
        prepared(job, true);
        people("POST", "/api/v1/load-requests/" + id + "/apply", b, "{\"jobId\":" + job + "}", 200);
        next();
        BusinessTime.setClockForTesting(Clock.fixed(Instant.now().plusSeconds(16 * 60), java.time.ZoneOffset.UTC));
        mvc.perform(get("/api/v1/load-requests/" + id).header("Authorization", a)).andExpect(jsonPath("$.job.status").value("FAILED")).andExpect(jsonPath("$.job.unsure").value(true));
        mvc.perform(get("/api/v1/load-requests/" + id).header("Authorization", a)).andExpect(jsonPath("$.status").value("APPROVED"));
    }

    @Test
    void importingTheSameRequestAgainChangesNothingAndANewOneReplacesAnUnapprovedOne() throws Exception {
        String a = token("OFFICE");
        long first = importRequest("20");
        assertEquals(first, importRequest("20"));
        long second = importRequest("21");
        assertTrue(second != first);
        mvc.perform(get("/api/v1/load-requests/" + first).header("Authorization", a)).andExpect(jsonPath("$.status").value("CANCELLED"));
        people("POST", "/api/v1/load-requests/" + second + "/approve", a, null, 200);
        long third = importRequest("22");                                                    // the earlier one is approved: the new one is ignored
        assertEquals(second, third);
        mvc.perform(post("/api/v1/connector/load-requests/import").header("X-Connector-Token", CT).contentType(MediaType.APPLICATION_JSON)
                .content(importBody("23").replace(tomorrow().toString(), BusinessTime.today().plusDays(9).toString()))).andExpect(status().isBadRequest());
    }

    @Test
    void theConnectorStatusShowsWhenItWasLastSeen() throws Exception {
        String a = token("OFFICE");
        mvc.perform(get("/api/v1/load-requests/connector-status").header("Authorization", a)).andExpect(jsonPath("$.online").value(false));
        next();
        mvc.perform(get("/api/v1/load-requests/connector-status").header("Authorization", a)).andExpect(jsonPath("$.online").value(true)).andExpect(jsonPath("$.signedIn").value(true));
    }

    @Test
    void aPreSalesListIsHandedOverAsAPreSalesLoadAndStaysApart() throws Exception {
        String a = token("OFFICE");
        String body = "{\"vehicle\":\"MAKOLARTM-A\",\"forDate\":\"" + tomorrow() + "\",\"requestedBy\":\"Connect Plus\",\"sourceRef\":\"presales-A\",\"source\":\"presales\",\"lines\":[{\"productName\":\"ALPHA 50G MRP 50.00\",\"asked\":40,\"onLorry\":null}]}";
        MvcResult r = mvc.perform(post("/api/v1/connector/load-requests/import").header("X-Connector-Token", CT).contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk()).andReturn();
        long id = Long.parseLong(r.getResponse().getContentAsString().replaceAll(".*\"id\":(\\d+).*", "$1"));
        mvc.perform(post("/api/v1/connector/load-requests/import").header("X-Connector-Token", CT).contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(jsonPath("$.outcome").value("unchanged"));
        mvc.perform(get("/api/v1/load-requests/" + id).header("Authorization", a)).andExpect(jsonPath("$.source").value("presales"));
        people("POST", "/api/v1/load-requests/" + id + "/approve", a, null, 200);
        people("POST", "/api/v1/load-requests/" + id + "/prepare", a, null, 200);
        String work = next();
        assertTrue(work.contains("\"source\":\"presales\"") && work.contains("MAKOLARTM-A"), work);
        mvc.perform(post("/api/v1/connector/load-requests/import").header("X-Connector-Token", CT).contentType(MediaType.APPLICATION_JSON).content(body.replace("\"presales\"", "\"other\"").replace("presales-A", "x"))).andExpect(status().isBadRequest());
    }

    @Test
    void theValueOfALoadInRupeesFollowsTheApprovedQuantitiesAndSaysWhenPricesAreMissing() throws Exception {
        String a = token("OFFICE");
        String body = "{\"vehicle\":\"MAKOLARTM-AV3\",\"forDate\":\"" + tomorrow() + "\",\"requestedBy\":\"x\",\"sourceRef\":\"val-1\",\"lines\":["
                + "{\"productName\":\"ALPHA 50G MRP 50.00\",\"asked\":72,\"price\":40.5},{\"productName\":\"BETA 100G MRP 100.00\",\"asked\":24,\"price\":90}]}";
        MvcResult r = mvc.perform(post("/api/v1/connector/load-requests/import").header("X-Connector-Token", CT).contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk()).andReturn();
        long id = Long.parseLong(r.getResponse().getContentAsString().replaceAll(".*\"id\":(\\d+).*", "$1"));
        mvc.perform(get("/api/v1/load-requests/" + id).header("Authorization", a)).andExpect(jsonPath("$.value").value(5076.0)).andExpect(jsonPath("$.valueComplete").value(true)).andExpect(jsonPath("$.lines[0].price").value(40.5));
        String line2 = mvc.perform(get("/api/v1/load-requests/" + id).header("Authorization", a)).andReturn().getResponse().getContentAsString().replaceAll(".*\"lines\":\\[\\{\"id\":\\d+.*?\\},\\{\"id\":(\\d+).*", "$1");
        people("PUT", "/api/v1/load-requests/" + id + "/lines", a, "{\"lines\":[{\"id\":" + line2 + ",\"approved\":0}]}", 200);
        mvc.perform(get("/api/v1/load-requests/" + id).header("Authorization", a)).andExpect(jsonPath("$.value").value(2916.0));
        // no prices known: no value and not complete
        long plain = importRequest("val-2");
        mvc.perform(get("/api/v1/load-requests/" + plain).header("Authorization", a)).andExpect(jsonPath("$.value").doesNotExist()).andExpect(jsonPath("$.valueComplete").value(false));
        // the same request handed in again with prices fills them in, even after approval, and changes nothing else
        people("POST", "/api/v1/load-requests/" + plain + "/approve", a, null, 200);
        mvc.perform(post("/api/v1/connector/load-requests/import").header("X-Connector-Token", CT).contentType(MediaType.APPLICATION_JSON)
                .content(importBody("val-2").replace("\"asked\":72,", "\"asked\":72,\"price\":10,").replace("\"asked\":24,", "\"asked\":24,\"price\":5,"))).andExpect(jsonPath("$.outcome").value("unchanged"));
        mvc.perform(get("/api/v1/load-requests/" + plain).header("Authorization", a)).andExpect(jsonPath("$.value").value(840.0)).andExpect(jsonPath("$.status").value("APPROVED")).andExpect(jsonPath("$.packs").value(96));
    }

    @Test
    void aRequestThatIsNotSavedCanBeCancelledButNotWhileTheConnectorIsWorkingOnIt() throws Exception {
        String a = token("OFFICE");
        long id = importRequest("30");
        people("POST", "/api/v1/load-requests/" + id + "/cancel", a, null, 200);
        mvc.perform(get("/api/v1/load-requests/" + id).header("Authorization", a)).andExpect(jsonPath("$.status").value("CANCELLED"));
        people("POST", "/api/v1/load-requests/" + id + "/cancel", a, null, 400);                 // already cancelled
        long id2 = importRequest("31");
        people("POST", "/api/v1/load-requests/" + id2 + "/approve", a, null, 200);
        people("POST", "/api/v1/load-requests/" + id2 + "/prepare", a, null, 200);
        next();                                                                                    // the connector is reading Connect Plus
        people("POST", "/api/v1/load-requests/" + id2 + "/cancel", a, null, 400);
        prepared(jobId(id2, a), true);                                                             // ready: cancelling takes the preparation with it
        people("POST", "/api/v1/load-requests/" + id2 + "/cancel", a, null, 200);
        mvc.perform(get("/api/v1/load-requests/" + id2).header("Authorization", a)).andExpect(jsonPath("$.status").value("CANCELLED")).andExpect(jsonPath("$.job.status").value("CANCELLED"));
        people("POST", "/api/v1/load-requests/" + id2 + "/cancel", token("SALES_REP"), null, 403);
    }

    @Test
    void theDailyStockReservationFollowsTheSameApprovalPrepareAndSecondPersonSavePath() throws Exception {
        String a = token("OFFICE"), b = token("OFFICE"), day = "{\"forDate\":\"" + tomorrow() + "\"}";
        people("POST", "/api/v1/load-requests/reservation", token("SALES_REP"), day, 403);
        MvcResult r = mvc.perform(post("/api/v1/load-requests/reservation").header("Authorization", a).contentType(MediaType.APPLICATION_JSON).content(day))
                .andExpect(status().isOk()).andExpect(jsonPath("$.kind").value("RESERVATION")).andExpect(jsonPath("$.lines.length()").value(0)).andExpect(jsonPath("$.status").value("NEW")).andReturn();
        long id = Long.parseLong(r.getResponse().getContentAsString().replaceAll(".*\"id\":(\\d+).*", "$1"));
        people("POST", "/api/v1/load-requests/reservation", a, day, 400);                          // one per day
        people("POST", "/api/v1/load-requests/" + id + "/approve", a, null, 200);                  // no quantities to approve
        people("POST", "/api/v1/load-requests/" + id + "/prepare", a, null, 200);
        String work = next();
        assertTrue(work.contains("\"kind\":\"RESERVATION\"") && work.contains("\"action\":\"PREPARE\"") && work.contains("\"lines\":[]"), work);
        String job = jobId(id, a);
        mvc.perform(post("/api/v1/connector/jobs/" + job + "/prepared").header("X-Connector-Token", CT).contentType(MediaType.APPLICATION_JSON)
                .content("{\"ok\":true,\"issues\":[],\"warnings\":[],\"plan\":{\"lines\":[[\"MAKOLARTM-A\",45151],[\"MAKOLARTM-AV3\",30096],[\"MAKOLARTM-AV2\",30059],[\"SMMTMAKOLA-A\",45100]],\"packs\":150406,\"amount\":0},\"fingerprint\":\"fp\"}")).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/load-requests/" + id).header("Authorization", b)).andExpect(jsonPath("$.job.status").value("READY")).andExpect(jsonPath("$.job.plan.lines.length()").value(4)).andExpect(jsonPath("$.job.plan.packs").value(150406)).andExpect(jsonPath("$.job.canApplyBy").value(true));
        people("POST", "/api/v1/load-requests/" + id + "/apply", a, "{\"jobId\":" + job + "}", 400);   // the approver cannot save it
        people("POST", "/api/v1/load-requests/" + id + "/apply", b, "{\"jobId\":" + job + "}", 200);
        assertTrue(next().contains("\"action\":\"APPLY\""));
        mvc.perform(post("/api/v1/connector/jobs/" + job + "/applied").header("X-Connector-Token", CT).contentType(MediaType.APPLICATION_JSON).content("{\"ok\":true,\"verified\":true,\"unsure\":false,\"result\":{}}")).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/load-requests/" + id).header("Authorization", a)).andExpect(jsonPath("$.status").value("SAVED"));
        // a cancelled reservation does not block a new one for the day
        String other = "{\"forDate\":\"" + tomorrow().plusDays(1) + "\"}";
        MvcResult r2 = mvc.perform(post("/api/v1/load-requests/reservation").header("Authorization", a).contentType(MediaType.APPLICATION_JSON).content(other)).andExpect(status().isOk()).andReturn();
        long id2 = Long.parseLong(r2.getResponse().getContentAsString().replaceAll(".*\"id\":(\\d+).*", "$1"));
        people("POST", "/api/v1/load-requests/" + id2 + "/cancel", a, null, 200);
        people("POST", "/api/v1/load-requests/reservation", a, other, 200);
    }

    // ---------------------------------------------------------------- the evening unload

    private long unload(String auth, String vehicle, String day, String counted, int expected) throws Exception {
        var res = mvc.perform(post("/api/v1/load-requests/unload").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                .content("{\"vehicle\":\"" + vehicle + "\",\"forDate\":\"" + day + "\",\"counted\":" + counted + "}")).andExpect(status().is(expected)).andReturn();
        return expected == 200 ? Long.parseLong(res.getResponse().getContentAsString().replaceAll(".*\"id\":(\\d+).*", "$1")) : -1;
    }

    private void unloadReady(long id, String auth, String fp) throws Exception {
        people("POST", "/api/v1/load-requests/" + id + "/prepare", auth, null, 200);
        next();
        String job = jobId(id, auth);
        mvc.perform(post("/api/v1/connector/jobs/" + job + "/prepared").header("X-Connector-Token", CT).contentType(MediaType.APPLICATION_JSON)
                .content("{\"ok\":true,\"issues\":[],\"warnings\":[],\"plan\":{\"lines\":[[\"ALPHA 50G MRP 50.00\",10]],\"packs\":10,\"amount\":0},\"fingerprint\":\"" + fp + "\"}")).andExpect(status().isNoContent());
    }

    @Test
    void anUnloadNeedsNoTypedCountButAGivenCountMustBeGoodAndOnlyAnotherPersonApprovesIt() throws Exception {
        String a = token("OFFICE"), b = token("OFFICE"), day = BusinessTime.today().toString(), av3 = "MAKOLARTM-AV3";
        unload(token("SALES_REP"), av3, day, "10", 403);
        unload(a, av3, day, "-1", 400);
        unload(a, "NOPE", day, "10", 400);
        unload(a, av3, BusinessTime.today().plusDays(1).toString(), "10", 400);
        long id = unload(a, av3, day, "10", 200);
        mvc.perform(get("/api/v1/load-requests/" + id).header("Authorization", a)).andExpect(jsonPath("$.kind").value("UNLOAD")).andExpect(jsonPath("$.counted").value(10)).andExpect(jsonPath("$.status").value("NEW")).andExpect(jsonPath("$.lines.length()").value(0));
        unload(b, av3, day, "10", 400);                                                       // one per lorry and day
        people("POST", "/api/v1/load-requests/" + id + "/approve", b, null, 400);            // nothing was read yet
        people("PUT", "/api/v1/load-requests/" + id + "/count", a, "{\"counted\":12}", 200);
        unloadReady(id, a, "fu");
        people("POST", "/api/v1/load-requests/" + id + "/approve", a, null, 400);            // the person who counted cannot approve the count
        people("PUT", "/api/v1/load-requests/" + id + "/count", a, "{\"counted\":13}", 200); // changing the count withdraws the reading
        people("POST", "/api/v1/load-requests/" + id + "/approve", b, null, 400);
        unloadReady(id, a, "fu");
        people("POST", "/api/v1/load-requests/" + id + "/approve", b, null, 200);
        people("PUT", "/api/v1/load-requests/" + id + "/count", a, "{\"counted\":14}", 400);  // approved: the count cannot move
        unload(a, "MAKOLARTM-AV2", day, "null", 200);                                        // no count at all is fine: the list that people approve is what is saved
    }

    @Test
    void anUnloadWithoutACountIsReadApprovedByOnePersonAndSavedByAnother() throws Exception {
        String a = token("OFFICE"), b = token("OFFICE"), c = token("OFFICE"), day = BusinessTime.today().toString();
        long id = unload(a, "MAKOLARTM-AV3", day, "null", 200);
        people("POST", "/api/v1/load-requests/" + id + "/prepare", a, null, 200);
        String work = next();
        assertTrue(work.contains("\"kind\":\"UNLOAD\"") && work.contains("\"action\":\"PREPARE\"") && work.contains("\"counted\":null") && work.contains("\"lines\":[]"), work);
        String job = jobId(id, a);
        mvc.perform(post("/api/v1/connector/jobs/" + job + "/prepared").header("X-Connector-Token", CT).contentType(MediaType.APPLICATION_JSON)
                .content("{\"ok\":true,\"issues\":[],\"warnings\":[\"A: sold 5 is more than loaded 4\"],\"plan\":{\"lines\":[[\"ALPHA 50G MRP 50.00\",10]],\"packs\":10,\"amount\":0},\"fingerprint\":\"fu\"}")).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/load-requests/" + id).header("Authorization", c)).andExpect(jsonPath("$.job.status").value("READY")).andExpect(jsonPath("$.job.plan.packs").value(10)).andExpect(jsonPath("$.job.plan.warnings.length()").value(1)).andExpect(jsonPath("$.job.canApplyBy").value(false));
        people("POST", "/api/v1/load-requests/" + id + "/approve", b, null, 200);
        people("POST", "/api/v1/load-requests/" + id + "/prepare", b, null, 400);            // approved: not silently read again
        people("POST", "/api/v1/load-requests/" + id + "/apply", b, "{\"jobId\":" + job + "}", 400);   // the approver cannot save it
        people("POST", "/api/v1/load-requests/" + id + "/apply", c, "{\"jobId\":" + job + "}", 200);
        String apply = next();
        assertTrue(apply.contains("\"action\":\"APPLY\"") && apply.contains("\"counted\":null") && apply.contains("\"fingerprint\":\"fu\""), apply);
        mvc.perform(post("/api/v1/connector/jobs/" + job + "/applied").header("X-Connector-Token", CT).contentType(MediaType.APPLICATION_JSON).content("{\"ok\":true,\"verified\":true,\"unsure\":false,\"result\":{}}")).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/load-requests/" + id).header("Authorization", a)).andExpect(jsonPath("$.status").value("SAVED"));
    }

    @Test
    void anUnloadNeverBlocksOrReplacesALoadDraftOfTheSameLorryAndDay() throws Exception {
        String a = token("OFFICE"), day = BusinessTime.today().toString();
        long id = unload(a, "MAKOLARTM-AV3", day, "10", 200);
        mvc.perform(post("/api/v1/connector/load-requests/import").header("X-Connector-Token", CT).contentType(MediaType.APPLICATION_JSON)
                .content("{\"vehicle\":\"MAKOLARTM-AV3\",\"forDate\":\"" + day + "\",\"requestedBy\":\"Test\",\"sourceRef\":\"ps-u\",\"source\":\"presales\",\"lines\":[{\"productName\":\"A MRP 10.00\",\"asked\":5,\"onLorry\":0,\"price\":9.0}]}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("created"));
        mvc.perform(get("/api/v1/load-requests/" + id).header("Authorization", a)).andExpect(jsonPath("$.status").value("NEW"));   // not cancelled by the new draft
    }

    // ---------------------------------------------------------------- the evening RD sales (read first, approve what was read, another person saves)

    private long rd(String auth, String vehicle, String day, int expected) throws Exception {
        var res = mvc.perform(post("/api/v1/load-requests/rd-sales").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                .content("{\"vehicle\":\"" + vehicle + "\",\"forDate\":\"" + day + "\"}")).andExpect(status().is(expected)).andReturn();
        return expected == 200 ? Long.parseLong(res.getResponse().getContentAsString().replaceAll(".*\"id\":(\\d+).*", "$1")) : -1;
    }

    private void rdReady(String job, String fp) throws Exception {
        mvc.perform(post("/api/v1/connector/jobs/" + job + "/prepared").header("X-Connector-Token", CT).contentType(MediaType.APPLICATION_JSON)
                .content("{\"ok\":true,\"issues\":[],\"warnings\":[\"bill 8837 (SIRIL STORES): market return 8491.50 taken off\"],\"plan\":{\"lines\":[[\"8834 ZEON STORES\",16632.96]],\"packs\":19,\"amount\":139037.66},\"fingerprint\":\"" + fp + "\"}")).andExpect(status().isNoContent());
    }

    @Test
    void rdSalesNeedAValidLorryAndDayAndOnlyOnePerLorryAndDay() throws Exception {
        String a = token("OFFICE"), day = BusinessTime.today().minusDays(1).toString(), av4 = "MAKOLARTM-AV4";
        rd(token("SALES_REP"), av4, day, 403);
        rd(a, "NOPE", day, 400);
        rd(a, av4, BusinessTime.today().plusDays(1).toString(), 400);
        rd(a, av4, BusinessTime.today().minusDays(9).toString(), 400);
        long id = rd(a, av4, day, 200);
        mvc.perform(get("/api/v1/load-requests/" + id).header("Authorization", a)).andExpect(jsonPath("$.kind").value("RD_SALES")).andExpect(jsonPath("$.status").value("NEW")).andExpect(jsonPath("$.lines.length()").value(0));
        rd(token("OFFICE"), av4, day, 400);
        people("POST", "/api/v1/load-requests/" + id + "/cancel", a, null, 200);
        rd(a, av4, day, 200);                                                                  // a cancelled one does not count
    }

    @Test
    void rdSalesCannotBeApprovedBeforeTheBillsAreReadAndOnlyAfterReadingAreSavedByAnotherPerson() throws Exception {
        String a = token("OFFICE"), b = token("OFFICE"), c = token("OFFICE"), day = BusinessTime.today().minusDays(1).toString();
        long id = rd(a, "MAKOLARTM-AV3", day, 200);
        people("POST", "/api/v1/load-requests/" + id + "/approve", b, null, 400);            // nothing was read yet
        people("POST", "/api/v1/load-requests/" + id + "/prepare", a, null, 200);            // reading needs no approval: it saves nothing
        String work = next();
        assertTrue(work.contains("\"kind\":\"RD_SALES\"") && work.contains("\"action\":\"PREPARE\"") && work.contains("\"lines\":[]"), work);
        String job = jobId(id, a);
        people("POST", "/api/v1/load-requests/" + id + "/approve", b, null, 400);            // the reading is not finished
        rdReady(job, "fr1");
        mvc.perform(get("/api/v1/load-requests/" + id).header("Authorization", a)).andExpect(jsonPath("$.job.status").value("READY")).andExpect(jsonPath("$.job.plan.packs").value(19)).andExpect(jsonPath("$.job.canApplyBy").value(false));
        people("POST", "/api/v1/load-requests/" + id + "/approve", b, null, 200);
        mvc.perform(get("/api/v1/load-requests/" + id).header("Authorization", c)).andExpect(jsonPath("$.status").value("APPROVED")).andExpect(jsonPath("$.job.canApplyBy").value(true));
        people("POST", "/api/v1/load-requests/" + id + "/prepare", b, null, 400);            // approved bills cannot be silently re-read
        people("POST", "/api/v1/load-requests/" + id + "/apply", b, "{\"jobId\":" + job + "}", 400);   // the approver cannot save
        people("POST", "/api/v1/load-requests/" + id + "/apply", c, "{\"jobId\":" + job + "}", 200);
        String apply = next();
        assertTrue(apply.contains("\"action\":\"APPLY\"") && apply.contains("\"kind\":\"RD_SALES\"") && apply.contains("\"fingerprint\":\"fr1\""), apply);
        mvc.perform(post("/api/v1/connector/jobs/" + job + "/applied").header("X-Connector-Token", CT).contentType(MediaType.APPLICATION_JSON).content("{\"ok\":true,\"verified\":true,\"unsure\":false,\"result\":{}}")).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/load-requests/" + id).header("Authorization", a)).andExpect(jsonPath("$.status").value("SAVED"));
    }

    @Test
    void rdSalesReadButNotApprovedCannotBeSavedByAnyone() throws Exception {
        String a = token("OFFICE"), c = token("OFFICE"), day = BusinessTime.today().minusDays(1).toString();
        long id = rd(a, "MAKOLARTM-AV3", day, 200);
        people("POST", "/api/v1/load-requests/" + id + "/prepare", a, null, 200); next(); String job = jobId(id, a); rdReady(job, "fr1");
        people("POST", "/api/v1/load-requests/" + id + "/apply", c, "{\"jobId\":" + job + "}", 400);
    }

    @Test
    void openingRdSalesAgainWithdrawsTheReadingSoNewBillsMustBeLookedAtAgain() throws Exception {
        String a = token("OFFICE"), b = token("OFFICE"), c = token("OFFICE"), day = BusinessTime.today().minusDays(1).toString();
        long id = rd(a, "MAKOLARTM-AV3", day, 200);
        people("POST", "/api/v1/load-requests/" + id + "/prepare", a, null, 200); next(); String job = jobId(id, a); rdReady(job, "fr1");
        people("POST", "/api/v1/load-requests/" + id + "/approve", b, null, 200);
        people("POST", "/api/v1/load-requests/" + id + "/reopen", b, null, 200);
        people("POST", "/api/v1/load-requests/" + id + "/apply", c, "{\"jobId\":" + job + "}", 400);   // the old reading is cancelled
        people("POST", "/api/v1/load-requests/" + id + "/approve", b, null, 400);            // and a new one is needed
        people("POST", "/api/v1/load-requests/" + id + "/prepare", a, null, 200);
    }

    @Test
    void rdSalesNeverBlockOrReplaceALoadDraftOfTheSameLorryAndDay() throws Exception {
        String a = token("OFFICE"), day = BusinessTime.today().toString();
        long id = rd(a, "MAKOLARTM-AV3", day, 200);
        mvc.perform(post("/api/v1/connector/load-requests/import").header("X-Connector-Token", CT).contentType(MediaType.APPLICATION_JSON)
                .content("{\"vehicle\":\"MAKOLARTM-AV3\",\"forDate\":\"" + day + "\",\"requestedBy\":\"Test\",\"sourceRef\":\"ps-rd\",\"source\":\"presales\",\"lines\":[{\"productName\":\"A MRP 10.00\",\"asked\":5,\"onLorry\":0,\"price\":9.0}]}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("created"));
        mvc.perform(get("/api/v1/load-requests/" + id).header("Authorization", a)).andExpect(jsonPath("$.status").value("NEW"));
    }

    // ---------------------------------------------------------------- Day End of a territory (read first, approve what was read, another person saves)

    private long dayEnd(String auth, String territory, String day, int expected) throws Exception {
        var res = mvc.perform(post("/api/v1/load-requests/day-end").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                .content("{\"territory\":\"" + territory + "\",\"forDate\":\"" + day + "\"}")).andExpect(status().is(expected)).andReturn();
        return expected == 200 ? Long.parseLong(res.getResponse().getContentAsString().replaceAll(".*\"id\":(\\d+).*", "$1")) : -1;
    }

    @Test
    void dayEndNeedsAKnownTerritoryAndARecentDayAndIsOnePerTerritoryAndDayWithoutDisturbingTheLorryLoads() throws Exception {
        String a = token("OFFICE"), day = BusinessTime.today().minusDays(1).toString();
        dayEnd(token("SALES_REP"), "MAKOLARTM-A", day, 403);
        dayEnd(a, "MAKOLARTM-AV4", day, 400);                                                   // a lorry is not a territory
        dayEnd(a, "NOPE", day, 400);
        dayEnd(a, "MAKOLARTM-A", BusinessTime.today().plusDays(1).toString(), 400);
        long id = dayEnd(a, "MAKOLARTM-A", day, 200);
        mvc.perform(get("/api/v1/load-requests/" + id).header("Authorization", a)).andExpect(jsonPath("$.kind").value("DAY_END")).andExpect(jsonPath("$.status").value("NEW"));
        dayEnd(token("OFFICE"), "MAKOLARTM-A", day, 400);
        dayEnd(a, "SMMTMAKOLA-A", day, 200);                                                    // the other territory is separate
        // lorry A has the same code as its territory: a load draft for lorry A must not be mixed up with the Day End
        mvc.perform(post("/api/v1/connector/load-requests/import").header("X-Connector-Token", CT).contentType(MediaType.APPLICATION_JSON)
                .content("{\"vehicle\":\"MAKOLARTM-A\",\"forDate\":\"" + BusinessTime.today() + "\",\"requestedBy\":\"Test\",\"sourceRef\":\"ps-de\",\"source\":\"presales\",\"lines\":[{\"productName\":\"A MRP 10.00\",\"asked\":5,\"onLorry\":0,\"price\":9.0}]}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("created"));
        people("POST", "/api/v1/load-requests/" + id + "/cancel", a, null, 200);
        dayEnd(a, "MAKOLARTM-A", day, 200);                                                     // a cancelled one does not count
    }

    @Test
    void dayEndIsReadFirstApprovedByOnePersonAndSavedByAnother() throws Exception {
        String a = token("OFFICE"), b = token("OFFICE"), c = token("OFFICE"), day = BusinessTime.today().minusDays(1).toString();
        long id = dayEnd(a, "MAKOLARTM-A", day, 200);
        people("POST", "/api/v1/load-requests/" + id + "/approve", b, null, 400);               // nothing was read yet
        people("POST", "/api/v1/load-requests/" + id + "/prepare", a, null, 200);
        String work = next();
        assertTrue(work.contains("\"kind\":\"DAY_END\"") && work.contains("\"action\":\"PREPARE\"") && work.contains("\"vehicle\":\"MAKOLARTM-A\""), work);
        String job = jobId(id, a);
        mvc.perform(post("/api/v1/connector/jobs/" + job + "/prepared").header("X-Connector-Token", CT).contentType(MediaType.APPLICATION_JSON)
                .content("{\"ok\":true,\"issues\":[],\"warnings\":[\"RD sales of this day are not confirmed yet\"],\"plan\":{\"lines\":[[\"MAKOLARTM-A: Loading Completed, Unloading Completed\",2]],\"packs\":4,\"amount\":0},\"fingerprint\":\"fd1\"}")).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/load-requests/" + id).header("Authorization", c)).andExpect(jsonPath("$.job.status").value("READY")).andExpect(jsonPath("$.job.canApplyBy").value(false));
        people("POST", "/api/v1/load-requests/" + id + "/approve", b, null, 200);
        people("POST", "/api/v1/load-requests/" + id + "/apply", b, "{\"jobId\":" + job + "}", 400);   // the approver cannot do it
        people("POST", "/api/v1/load-requests/" + id + "/apply", c, "{\"jobId\":" + job + "}", 200);
        String apply = next();
        assertTrue(apply.contains("\"action\":\"APPLY\"") && apply.contains("\"kind\":\"DAY_END\"") && apply.contains("\"fingerprint\":\"fd1\""), apply);
        mvc.perform(post("/api/v1/connector/jobs/" + job + "/applied").header("X-Connector-Token", CT).contentType(MediaType.APPLICATION_JSON).content("{\"ok\":true,\"verified\":true,\"unsure\":false,\"result\":{}}")).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/load-requests/" + id).header("Authorization", a)).andExpect(jsonPath("$.status").value("SAVED"));
    }
}
