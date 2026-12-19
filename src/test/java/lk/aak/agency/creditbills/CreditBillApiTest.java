package lk.aak.agency.creditbills;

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
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Credit bills: captured from a saved RD sales step, followed up per shop, paid in parts, never touching cash flow, every correction a reversal. */
@SpringBootTest(properties = "app.connector.token=test-connector-token-0123456789-abcdef")
@AutoConfigureMockMvc
@Transactional
class CreditBillApiTest {

    private static final String CT = "test-connector-token-0123456789-abcdef";
    private static final String AV3 = "MAKOLARTM-AV3";

    @Autowired private MockMvc mvc;
    @Autowired private SystemUserRepository users;
    @Autowired private PasswordEncoder encoder;
    @Autowired private JwtService jwt;

    @AfterEach
    void clock() { BusinessTime.resetClock(); }

    private String token(String role) {
        SystemUser u = users.save(new SystemUser("cb_" + UUID.randomUUID().toString().substring(0, 8), encoder.encode("password1"), "Test User", role, true));
        return "Bearer " + jwt.generateAccessToken(u.getUsername(), u.getRole());
    }

    private String people(String method, String url, String auth, String body, int expected) throws Exception {
        var b = switch (method) { case "GET" -> get(url); default -> post(url); };
        b.header("Authorization", auth);
        if (body != null) b.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(b).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString();
    }

    private String connector(String url, String body) throws Exception {
        return mvc.perform(post(url).header("X-Connector-Token", CT).contentType(MediaType.APPLICATION_JSON).content(body)).andReturn().getResponse().getContentAsString();
    }

    /** Runs the whole RD sales path (read, approve by b, save by c, connector says saved) with the given bills, as the real flow does. */
    private long savedRdSales(String lorry, LocalDate day, String linesJson, String a, String b, String c) throws Exception {
        String created = people("POST", "/api/v1/load-requests/rd-sales", a, "{\"vehicle\":\"" + lorry + "\",\"forDate\":\"" + day + "\"}", 200);
        long id = Long.parseLong(created.replaceAll(".*\"id\":(\\d+).*", "$1"));
        people("POST", "/api/v1/load-requests/" + id + "/prepare", a, null, 200);
        connector("/api/v1/connector/jobs/next", "{\"signedIn\":true,\"note\":\"test\"}");
        String job = people("GET", "/api/v1/load-requests/" + id, a, null, 200).replaceAll(".*\"job\":\\{\"id\":(\\d+).*", "$1");
        connector("/api/v1/connector/jobs/" + job + "/prepared", "{\"ok\":true,\"issues\":[],\"warnings\":[],\"plan\":{\"lines\":" + linesJson + ",\"packs\":5,\"amount\":1},\"fingerprint\":\"fp\"}");
        people("POST", "/api/v1/load-requests/" + id + "/approve", b, null, 200);
        people("POST", "/api/v1/load-requests/" + id + "/apply", c, "{\"jobId\":" + job + "}", 200);
        connector("/api/v1/connector/jobs/next", "{\"signedIn\":true,\"note\":\"test\"}");
        connector("/api/v1/connector/jobs/" + job + "/applied", "{\"ok\":true,\"verified\":true,\"unsure\":false,\"result\":{}}");
        return id;
    }

    private static final String TWO_BILLS = "[[\"8834 ZEON STORES\",16632.96],[\"8836 SIRIL STORES\",1000.00]]";

    @Test
    void savingRdSalesAddsEveryBillToTheFollowUpListOnceAndNothingBeforeItIsSaved() throws Exception {
        String a = token("OFFICE"), b = token("OFFICE"), c = token("OFFICE"), day = BusinessTime.today().minusDays(1).toString();
        // a reading that is only READY (not approved, not saved) adds nothing
        String created = people("POST", "/api/v1/load-requests/rd-sales", a, "{\"vehicle\":\"" + AV3 + "\",\"forDate\":\"" + day + "\"}", 200);
        long id = Long.parseLong(created.replaceAll(".*\"id\":(\\d+).*", "$1"));
        people("POST", "/api/v1/load-requests/" + id + "/prepare", a, null, 200);
        connector("/api/v1/connector/jobs/next", "{\"signedIn\":true,\"note\":\"test\"}");
        String job = people("GET", "/api/v1/load-requests/" + id, a, null, 200).replaceAll(".*\"job\":\\{\"id\":(\\d+).*", "$1");
        connector("/api/v1/connector/jobs/" + job + "/prepared", "{\"ok\":true,\"issues\":[],\"warnings\":[],\"plan\":{\"lines\":" + TWO_BILLS + ",\"packs\":5,\"amount\":1},\"fingerprint\":\"fp\"}");
        mvc.perform(get("/api/v1/credit-bills").header("Authorization", a)).andExpect(jsonPath("$.length()").value(0));
        // saved -> both bills appear, with the shop name split from the bill number
        people("POST", "/api/v1/load-requests/" + id + "/approve", b, null, 200);
        people("POST", "/api/v1/load-requests/" + id + "/apply", c, "{\"jobId\":" + job + "}", 200);
        connector("/api/v1/connector/jobs/next", "{\"signedIn\":true,\"note\":\"test\"}");
        connector("/api/v1/connector/jobs/" + job + "/applied", "{\"ok\":true,\"verified\":true,\"unsure\":false,\"result\":{}}");
        mvc.perform(get("/api/v1/credit-bills").header("Authorization", a))
                .andExpect(jsonPath("$.length()").value(2)).andExpect(jsonPath("$[0].billNo").value("8834")).andExpect(jsonPath("$[0].shopName").value("ZEON STORES"))
                .andExpect(jsonPath("$[0].vehicle").value(AV3)).andExpect(jsonPath("$[0].netAmount").value(16632.96)).andExpect(jsonPath("$[0].status").value("OPEN")).andExpect(jsonPath("$[0].daysOpen").value(1));
        // running the catch-up again adds nothing twice
        mvc.perform(post("/api/v1/credit-bills/backfill").header("Authorization", a)).andExpect(status().isOk()).andExpect(jsonPath("$.billsAdded").value(0));
    }

    @Test
    void aFailedSaveAddsNoBills() throws Exception {
        String a = token("OFFICE"), b = token("OFFICE"), c = token("OFFICE"), day = BusinessTime.today().minusDays(1).toString();
        String created = people("POST", "/api/v1/load-requests/rd-sales", a, "{\"vehicle\":\"" + AV3 + "\",\"forDate\":\"" + day + "\"}", 200);
        long id = Long.parseLong(created.replaceAll(".*\"id\":(\\d+).*", "$1"));
        people("POST", "/api/v1/load-requests/" + id + "/prepare", a, null, 200);
        connector("/api/v1/connector/jobs/next", "{\"signedIn\":true,\"note\":\"test\"}");
        String job = people("GET", "/api/v1/load-requests/" + id, a, null, 200).replaceAll(".*\"job\":\\{\"id\":(\\d+).*", "$1");
        connector("/api/v1/connector/jobs/" + job + "/prepared", "{\"ok\":true,\"issues\":[],\"warnings\":[],\"plan\":{\"lines\":" + TWO_BILLS + ",\"packs\":5,\"amount\":1},\"fingerprint\":\"fp\"}");
        people("POST", "/api/v1/load-requests/" + id + "/approve", b, null, 200);
        people("POST", "/api/v1/load-requests/" + id + "/apply", c, "{\"jobId\":" + job + "}", 200);
        connector("/api/v1/connector/jobs/next", "{\"signedIn\":true,\"note\":\"test\"}");
        connector("/api/v1/connector/jobs/" + job + "/applied", "{\"ok\":false,\"verified\":false,\"unsure\":false,\"error\":\"Connect Plus refused\"}");
        mvc.perform(get("/api/v1/credit-bills").header("Authorization", a)).andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void onlyOwnerAndOfficeCanSeeOrChangeTheList() throws Exception {
        String rep = token("SALES_REP");
        people("GET", "/api/v1/credit-bills", rep, null, 403);
        people("GET", "/api/v1/credit-bills/summary", rep, null, 403);
        people("POST", "/api/v1/credit-bills/1/payments", rep, "{\"amount\":1,\"method\":\"CASH\"}", 403);
        people("POST", "/api/v1/credit-bills/backfill", rep, null, 403);
        mvc.perform(get("/api/v1/credit-bills")).andExpect(status().isUnauthorized());
    }

    private long firstBill(String a, String shop) throws Exception {
        String list = people("GET", "/api/v1/credit-bills?q=" + shop, a, null, 200);
        return Long.parseLong(list.replaceAll("^\\[\\{\"id\":(\\d+).*", "$1"));
    }

    @Test
    void paymentsAreCheckedAddUpAndAreReversedNeverDeleted() throws Exception {
        String a = token("OFFICE"), b = token("OFFICE"), c = token("OFFICE"), day = BusinessTime.today().minusDays(2).toString();
        savedRdSales(AV3, LocalDate.parse(day), TWO_BILLS, a, b, c);
        long bill = firstBill(a, "ZEON");
        String url = "/api/v1/credit-bills/" + bill + "/payments";
        people("POST", url, a, "{\"amount\":0,\"method\":\"CASH\"}", 400);                                           // nothing
        people("POST", url, a, "{\"amount\":20000,\"method\":\"CASH\"}", 400);                                       // more than owed
        people("POST", url, a, "{\"amount\":100,\"method\":\"GOLD\"}", 400);                                         // unknown way to pay
        people("POST", url, a, "{\"amount\":100,\"method\":\"CHEQUE\"}", 400);                                       // cheque needs number and date
        people("POST", url, a, "{\"amount\":100,\"method\":\"CASH\",\"receivedOn\":\"" + BusinessTime.today().plusDays(1) + "\"}", 400);   // not the future
        people("POST", url, a, "{\"amount\":100,\"method\":\"CASH\",\"receivedOn\":\"" + BusinessTime.today().minusDays(30) + "\"}", 400); // not before the bill
        people("POST", url, a, "{\"amount\":6632.96,\"method\":\"CASH\"}", 200);
        mvc.perform(get("/api/v1/credit-bills?q=ZEON").header("Authorization", a)).andExpect(jsonPath("$[0].status").value("PARTLY_PAID")).andExpect(jsonPath("$[0].paidAmount").value(6632.96)).andExpect(jsonPath("$[0].outstanding").value(10000.0));
        people("POST", url, a, "{\"amount\":10000.01,\"method\":\"BANK\"}", 400);                                    // more than what is left
        String paid = people("POST", url, b, "{\"amount\":10000,\"method\":\"CHEQUE\",\"chequeNo\":\"123456\",\"chequeDate\":\"" + BusinessTime.today().plusDays(7) + "\"}", 200);
        mvc.perform(get("/api/v1/credit-bills?q=ZEON").header("Authorization", a)).andExpect(jsonPath("$.length()").value(0));   // fully paid leaves the open list
        mvc.perform(get("/api/v1/credit-bills?state=paid&q=ZEON").header("Authorization", a)).andExpect(jsonPath("$[0].status").value("PAID")).andExpect(jsonPath("$[0].payments.length()").value(2));
        // a wrong cheque is reversed with a reason (never deleted) and the bill is owed again
        long pid = Long.parseLong(paid.replaceAll(".*\"payments\":\\[\\{\"id\":\\d+.*?\\},\\{\"id\":(\\d+).*", "$1"));
        people("POST", "/api/v1/credit-bills/payments/" + pid + "/reverse", a, "{\"reason\":\"\"}", 400);
        people("POST", "/api/v1/credit-bills/payments/" + pid + "/reverse", a, "{\"reason\":\"cheque bounced\"}", 200);
        people("POST", "/api/v1/credit-bills/payments/" + pid + "/reverse", a, "{\"reason\":\"again\"}", 400);
        mvc.perform(get("/api/v1/credit-bills?q=ZEON").header("Authorization", a)).andExpect(jsonPath("$[0].status").value("PARTLY_PAID")).andExpect(jsonPath("$[0].outstanding").value(10000.0))
                .andExpect(jsonPath("$[0].payments.length()").value(2)).andExpect(jsonPath("$[0].payments[1].reversed").value(true)).andExpect(jsonPath("$[0].payments[1].reversalNote").value("cheque bounced"));
    }

    @Test
    void theSummaryGivesWhatIsOwedPerShopLorryAndAge() throws Exception {
        String a = token("OFFICE"), b = token("OFFICE"), c = token("OFFICE");
        savedRdSales(AV3, BusinessTime.today().minusDays(2), TWO_BILLS, a, b, c);                         // 2 days old: 17,632.96
        savedRdSales("MAKOLARTM-AV4", BusinessTime.today().minusDays(4), "[[\"77 ZEON STORES\",500.00]]", a, b, c);   // 4 days old, same shop, other lorry
        people("POST", "/api/v1/credit-bills/" + firstBill(a, "SIRIL") + "/payments", a, "{\"amount\":400,\"method\":\"CASH\"}", 200);
        mvc.perform(get("/api/v1/credit-bills/summary").header("Authorization", a)).andExpect(status().isOk())
                .andExpect(jsonPath("$.openBills").value(3)).andExpect(jsonPath("$.outstanding").value(17732.96)).andExpect(jsonPath("$.collectedTotal").value(400.0))
                .andExpect(jsonPath("$.ageing.upTo7").value(17732.96)).andExpect(jsonPath("$.ageing.over30").value(0))
                .andExpect(jsonPath("$.lorries.length()").value(2)).andExpect(jsonPath("$.shops[0].shopName").value("ZEON STORES")).andExpect(jsonPath("$.shops[0].openBills").value(2))
                .andExpect(jsonPath("$.shops[0].outstanding").value(17132.96)).andExpect(jsonPath("$.shops[0].oldestDays").value(4)).andExpect(jsonPath("$.shops[1].outstanding").value(600.0));
    }

    @Test
    void billsOfAReadingConfirmedByHandInConnectPlusCanBeTakenOnceAfterAPersonSaysSo() throws Exception {
        String a = token("OFFICE"), day = BusinessTime.today().minusDays(1).toString();
        String created = people("POST", "/api/v1/load-requests/rd-sales", a, "{\"vehicle\":\"" + AV3 + "\",\"forDate\":\"" + day + "\"}", 200);
        long id = Long.parseLong(created.replaceAll(".*\"id\":(\\d+).*", "$1"));
        people("POST", "/api/v1/credit-bills/from-reading/" + id, a, "{\"confirmedAsCredit\":true}", 400);          // nothing was read yet
        people("POST", "/api/v1/load-requests/" + id + "/prepare", a, null, 200);
        connector("/api/v1/connector/jobs/next", "{\"signedIn\":true,\"note\":\"test\"}");
        String job = people("GET", "/api/v1/load-requests/" + id, a, null, 200).replaceAll(".*\"job\":\\{\"id\":(\\d+).*", "$1");
        connector("/api/v1/connector/jobs/" + job + "/prepared", "{\"ok\":true,\"issues\":[],\"warnings\":[],\"plan\":{\"lines\":" + TWO_BILLS + ",\"packs\":5,\"amount\":1},\"fingerprint\":\"fp\"}");
        people("POST", "/api/v1/credit-bills/from-reading/" + id, token("SALES_REP"), "{\"confirmedAsCredit\":true}", 403);
        people("POST", "/api/v1/credit-bills/from-reading/" + id, a, "{\"confirmedAsCredit\":false}", 400);         // a person must say so
        assertTrue(people("POST", "/api/v1/credit-bills/from-reading/" + id, a, "{\"confirmedAsCredit\":true}", 200).contains("\"billsAdded\":2"));
        assertTrue(people("POST", "/api/v1/credit-bills/from-reading/" + id, a, "{\"confirmedAsCredit\":true}", 200).contains("\"billsAdded\":0"));   // not twice
        mvc.perform(get("/api/v1/credit-bills").header("Authorization", a)).andExpect(jsonPath("$.length()").value(2));
    }

    @Test
    void aReadingWithProblemsCannotBeTakenOntoTheList() throws Exception {
        String a = token("OFFICE"), day = BusinessTime.today().minusDays(1).toString();
        String created = people("POST", "/api/v1/load-requests/rd-sales", a, "{\"vehicle\":\"" + AV3 + "\",\"forDate\":\"" + day + "\"}", 200);
        long id = Long.parseLong(created.replaceAll(".*\"id\":(\\d+).*", "$1"));
        people("POST", "/api/v1/load-requests/" + id + "/prepare", a, null, 200);
        connector("/api/v1/connector/jobs/next", "{\"signedIn\":true,\"note\":\"test\"}");
        String job = people("GET", "/api/v1/load-requests/" + id, a, null, 200).replaceAll(".*\"job\":\\{\"id\":(\\d+).*", "$1");
        connector("/api/v1/connector/jobs/" + job + "/prepared", "{\"ok\":false,\"issues\":[\"count differs\"],\"warnings\":[],\"plan\":{\"lines\":" + TWO_BILLS + ",\"packs\":5,\"amount\":1},\"fingerprint\":\"fp\"}");
        people("POST", "/api/v1/credit-bills/from-reading/" + id, a, "{\"confirmedAsCredit\":true}", 400);
        mvc.perform(get("/api/v1/credit-bills").header("Authorization", a)).andExpect(jsonPath("$.length()").value(0));
    }
}
