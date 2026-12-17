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
}
