package lk.aak.agency.cashsheets;

import lk.aak.agency.model.SystemUser;
import lk.aak.agency.repository.SystemUserRepository;
import lk.aak.agency.security.jwt.JwtService;
import lk.aak.agency.util.BusinessTime;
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
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Cash sheets: asking for the bills only READS them; what was read is printed; nothing is approved or saved. */
@SpringBootTest(properties = "app.connector.token=test-connector-token-0123456789-abcdef")
@AutoConfigureMockMvc
@Transactional
class CashSheetApiTest {

    private static final String CT = "test-connector-token-0123456789-abcdef";
    private static final String TWO_BILLS = "[[\"8834 ZEON STORES\",16632.96],[\"8836 SIRIL STORES\",1000.00]]";

    @Autowired private MockMvc mvc;
    @Autowired private SystemUserRepository users;
    @Autowired private PasswordEncoder encoder;
    @Autowired private JwtService jwt;

    private String token(String role) {
        SystemUser u = users.save(new SystemUser("cs_" + UUID.randomUUID().toString().substring(0, 8), encoder.encode("password1"), "Test User", role, true));
        return "Bearer " + jwt.generateAccessToken(u.getUsername(), u.getRole());
    }

    private String connector(String url, String body) throws Exception {
        return mvc.perform(post(url).header("X-Connector-Token", CT).contentType(MediaType.APPLICATION_JSON).content(body)).andReturn().getResponse().getContentAsString();
    }

    private static String q(LocalDate d, LocalDate b) { return "?date=" + d + "&billDate=" + b; }

    @Test
    void lookingCreatesNothingAskingReadsEveryLorryOnceAndTheReadingIsPrintedWithoutBeingSaved() throws Exception {
        String auth = token("OFFICE");
        LocalDate delivery = BusinessTime.today(), bills = delivery.minusDays(1);

        // looking is free of side effects
        mvc.perform(get("/api/v1/cash-sheets" + q(delivery, bills)).header("Authorization", auth))
                .andExpect(status().isOk()).andExpect(jsonPath("$.lorries.length()").value(5)).andExpect(jsonPath("$.lorries[0].state").value("NOT_ASKED")).andExpect(jsonPath("$.allRead").value(false));
        mvc.perform(get("/api/v1/load-requests").header("Authorization", auth)).andExpect(jsonPath("$.length()").value(0));

        // asking starts one RD sales reading per lorry; asking again does not start more
        mvc.perform(post("/api/v1/cash-sheets/read" + q(delivery, bills)).header("Authorization", auth))
                .andExpect(status().isOk()).andExpect(jsonPath("$.anyReading").value(true)).andExpect(jsonPath("$.lorries[0].state").value("READING"));
        mvc.perform(post("/api/v1/cash-sheets/read" + q(delivery, bills)).header("Authorization", auth)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/load-requests").header("Authorization", auth)).andExpect(jsonPath("$.length()").value(5));

        // the connector works one job at a time, oldest first: A and AV2 are blocked, AV3 is read (two bills), AV4 is being read, SM-A is waiting
        String reqId = null;
        for (int i = 0; i < 4; i++) {
            String work = connector("/api/v1/connector/jobs/next", "{\"signedIn\":true,\"note\":\"test\"}");
            String job = work.replaceAll(".*\"jobId\":(\\d+).*", "$1");
            if (work.contains("\"vehicle\":\"MAKOLARTM-AV3\"")) {
                reqId = work.replaceAll(".*\"requestId\":(\\d+).*", "$1");
                connector("/api/v1/connector/jobs/" + job + "/prepared", "{\"ok\":true,\"issues\":[],\"warnings\":[],\"plan\":{\"lines\":" + TWO_BILLS + ",\"packs\":5,\"amount\":1},\"fingerprint\":\"fp\"}");
            } else if (i == 1) {
                connector("/api/v1/connector/jobs/" + job + "/prepared", "{\"ok\":false,\"issues\":[\"Connect Plus lists no RD sales for this lorry and day, so there is nothing to confirm here.\"],\"warnings\":[],\"plan\":{\"lines\":[],\"packs\":0,\"amount\":0},\"fingerprint\":\"fp\"}");
            } else if (i < 2) {
                connector("/api/v1/connector/jobs/" + job + "/prepared", "{\"ok\":false,\"issues\":[\"Not signed in\"],\"warnings\":[],\"plan\":{\"lines\":[],\"packs\":0,\"amount\":0},\"fingerprint\":\"fp\"}");
            }
        }
        assertTrue(reqId != null);

        mvc.perform(get("/api/v1/cash-sheets" + q(delivery, bills)).header("Authorization", auth))
                .andExpect(jsonPath("$.lorries[2].code").value("MAKOLARTM-AV3")).andExpect(jsonPath("$.lorries[2].state").value("READ"))
                .andExpect(jsonPath("$.lorries[2].billCount").value(2)).andExpect(jsonPath("$.lorries[2].total").value(17632.96))
                .andExpect(jsonPath("$.lorries[2].bills[0].no").value("8834")).andExpect(jsonPath("$.lorries[2].bills[0].shop").value("ZEON STORES"))
                .andExpect(jsonPath("$.lorries[1].state").value("READ")).andExpect(jsonPath("$.lorries[1].billCount").value(0))
                .andExpect(jsonPath("$.lorries[0].state").value("BLOCKED")).andExpect(jsonPath("$.lorries[0].billCount").value(0)).andExpect(jsonPath("$.lorries[0].message").value("Not signed in")).andExpect(jsonPath("$.lorries[3].state").value("READING"))
                .andExpect(jsonPath("$.lorries[2].billDate").value(bills.toString())).andExpect(jsonPath("$.lorries[3].billDate").value(delivery.toString()))
                .andExpect(jsonPath("$.allRead").value(false));

        // it prints (landscape PDF), and nothing was approved or saved
        byte[] pdf = mvc.perform(get("/api/v1/cash-sheets/pdf" + q(delivery, bills)).header("Authorization", auth))
                .andExpect(status().isOk()).andExpect(content().contentType(MediaType.APPLICATION_PDF)).andReturn().getResponse().getContentAsByteArray();
        assertEquals("%PDF", new String(pdf, 0, 4));
        assertTrue(pdf.length > 3000);
        mvc.perform(get("/api/v1/load-requests/" + reqId).header("Authorization", auth)).andExpect(jsonPath("$.status").value("NEW"));
        mvc.perform(get("/api/v1/credit-bills").header("Authorization", auth)).andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void sheetsAreForOwnerAndOfficeOnly() throws Exception {
        mvc.perform(get("/api/v1/cash-sheets")).andExpect(status().is4xxClientError());
        mvc.perform(get("/api/v1/cash-sheets/pdf")).andExpect(status().is4xxClientError());
        mvc.perform(post("/api/v1/cash-sheets/read")).andExpect(status().is4xxClientError());
    }

    @Test
    void aBillDateAfterTheDeliveryDayIsRefused() throws Exception {
        String auth = token("OFFICE");
        LocalDate d = BusinessTime.today();
        mvc.perform(get("/api/v1/cash-sheets" + q(d, d.plusDays(1))).header("Authorization", auth)).andExpect(status().is4xxClientError());
    }
}
