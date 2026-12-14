package br.com.devleo.partecerta;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import br.com.devleo.partecerta.auth.OneTimeCode.Purpose;
import br.com.devleo.partecerta.auth.OneTimeCodes;
import br.com.devleo.partecerta.common.error.ApiException;
import br.com.devleo.partecerta.user.User;
import br.com.devleo.partecerta.user.UserRepository;

/** Correções da auditoria de segurança de dezembro de 2026. */
@IntegrationTest
class SecurityFixesTest {

    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0x0D, 'I', 'H'};
    private static final String CARD = "{\"nickname\":\"Nubank\",\"brand\":\"MASTERCARD\",\"closingDay\":28,\"dueDay\":8}";

    @Autowired
    MockMvc mvc;

    @Autowired
    RecordingMailer mailer;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    OneTimeCodes codes;

    @Autowired
    UserRepository users;

    @Test
    void loginQueLeuASenhaAntesDaTrocaDeixaDeValer() throws Exception {
        ApiClient conta = ApiClient.register(mvc, "Atrasada");
        conta.get("/api/v1/me").andExpect(status().isOk());
        // o mesmo que uma troca de senha que terminou depois que este login conferiu a senha antiga
        jdbc.update("update users set credentials_version = credentials_version + 1 where email = ?", conta.email());
        conta.get("/api/v1/me").andExpect(status().isUnauthorized());
    }

    @Test
    void loginPendenteDeCodigoNaoSobreviveATrocaDeSenha() throws Exception {
        ApiClient dona = ApiClient.register(mvc, "Pendente");
        String email = dona.email();
        enableTwoFactor(dona);

        ApiClient intruso = ApiClient.anonymous(mvc);
        intruso.login(email, ApiClient.PASSWORD).andExpect(status().isAccepted());
        String code = mailer.lastCode(email);
        dona.put("/api/v1/me/password", "{\"currentPassword\":\"%s\",\"newPassword\":\"nova-senha-456\"}"
                .formatted(ApiClient.PASSWORD)).andExpect(status().isNoContent());

        intruso.post("/api/v1/auth/login/2fa", "{\"code\":\"%s\"}".formatted(code))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("LOGIN_EXPIRED"));
        dona.get("/api/v1/me").andExpect(status().isOk());
    }

    @Test
    void trocarASenhaInvalidaOLinkDeRedefinicaoAberto() throws Exception {
        ApiClient dona = ApiClient.register(mvc, "Linkada");
        String email = dona.email();
        ApiClient.anonymous(mvc).post("/api/v1/auth/password/forgot", "{\"email\":\"%s\"}".formatted(email));
        String token = mailer.lastResetToken(email);
        dona.put("/api/v1/me/password", "{\"currentPassword\":\"%s\",\"newPassword\":\"nova-senha-456\"}"
                .formatted(ApiClient.PASSWORD)).andExpect(status().isNoContent());

        ApiClient.anonymous(mvc).post("/api/v1/auth/password/reset",
                "{\"token\":\"%s\",\"newPassword\":\"senha-do-intruso\"}".formatted(token))
                .andExpect(jsonPath("$.code").value("INVALID_RESET_TOKEN"));
    }

    @Test
    void linksDeRedefinicaoTemLimiteSemRevelarAConta() throws Exception {
        String email = ApiClient.register(mvc, "Inundada").email();
        ApiClient anon = ApiClient.anonymous(mvc);
        for (int i = 0; i < 7; i++) {
            anon.post("/api/v1/auth/password/forgot", "{\"email\":\"%s\"}".formatted(email))
                    .andExpect(status().isNoContent());
        }
        assertThat(mailer.to(email).stream().filter(m -> m.text().contains("redefinir-senha")).count()).isEqualTo(5);
    }

    @Test
    void tentativasSimultaneasNaoPassamDoLimiteDeCincoErros() throws Exception {
        User user = users.findByEmail(ApiClient.register(mvc, "Paralela").email()).orElseThrow();
        String right = codes.issueNumeric(user, Purpose.LOGIN);
        String wrong = right.equals("000000") ? "111111" : "000000";

        List<Callable<String>> guesses = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            guesses.add(() -> {
                try {
                    codes.verifyNumeric(user.getId(), Purpose.LOGIN, wrong);
                    return "OK";
                } catch (ApiException e) {
                    return e.getCode();
                }
            });
        }
        List<String> results = runAll(guesses);
        // só 4 erros comuns: o quinto fecha o código, e os outros já o encontram fechado
        assertThat(results).filteredOn("INVALID_CODE"::equals).hasSize(4);
        assertThat(results).doesNotContain("OK");
        assertThat(jdbc.queryForObject("select attempts from one_time_code where user_id = ? and purpose = 'LOGIN'",
                Integer.class, user.getId())).isEqualTo(5);
    }

    @Test
    void codigosPedidosAoMesmoTempoRespeitamOLimite() throws Exception {
        User user = users.findByEmail(ApiClient.register(mvc, "Pedinte").email()).orElseThrow();
        List<Callable<Boolean>> requests = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            requests.add(() -> {
                try {
                    codes.issueNumeric(user, Purpose.LOGIN);
                    return true;
                } catch (ApiException e) {
                    return false;
                }
            });
        }
        assertThat(runAll(requests)).filteredOn(Boolean::booleanValue).hasSize(5);
        assertThat(jdbc.queryForObject("select count(*) from one_time_code where user_id = ? and used_at is null",
                Integer.class, user.getId())).isOne();
    }

    @Test
    void comprovantesTemCotaPorConta() throws Exception {
        ApiClient eva = ApiClient.register(mvc, "Acumuladora");
        long cardId = ApiClient.id(eva.post("/api/v1/cards", CARD));
        long first = ApiClient.id(eva.post("/api/v1/cards/" + cardId + "/purchases", """
                {"description": "Mercado", "totalAmount": 120.00, "purchaseDate": "2026-03-10"}"""));
        long second = ApiClient.id(eva.post("/api/v1/cards/" + cardId + "/purchases", """
                {"description": "Farmácia", "totalAmount": 30.00, "purchaseDate": "2026-03-11"}"""));
        eva.upload("/api/v1/purchases/" + first + "/receipt", "a.png", "image/png", PNG).andExpect(status().isOk());
        // o comprovante guardado passa a "pesar" quase a cota inteira
        jdbc.update("update purchase_receipt set size_bytes = ? where purchase_id = ?", 200 * 1024 * 1024 - 5, first);

        eva.upload("/api/v1/purchases/" + second + "/receipt", "b.png", "image/png", PNG)
                .andExpect(status().isContentTooLarge())
                .andExpect(jsonPath("$.code").value("RECEIPT_QUOTA_EXCEEDED"));
        // trocar o próprio comprovante grande não conta o antigo
        eva.upload("/api/v1/purchases/" + first + "/receipt", "c.png", "image/png", PNG).andExpect(status().isOk());
    }

    @Test
    void recorrenteRecusaDatasForaDoIntervalo() throws Exception {
        ApiClient leo = ApiClient.register(mvc, "Datas");
        long cardId = ApiClient.id(leo.post("/api/v1/cards", CARD));
        leo.post("/api/v1/cards/" + cardId + "/recurring", """
                {"description": "Antiga", "amount": 10.00, "startDate": "1900-01-10"}""")
                .andExpect(jsonPath("$.code").value("INVALID_START_DATE"));
        long id = ApiClient.id(leo.post("/api/v1/cards/" + cardId + "/recurring", """
                {"description": "Spotify", "amount": 21.90, "startDate": "2026-03-10"}"""));
        leo.post("/api/v1/recurring/" + id + "/prices", "{\"fromMonth\":\"9999-12\",\"amount\":30.00}")
                .andExpect(jsonPath("$.code").value("MONTH_TOO_FAR"));
        leo.get("/api/v1/cards/" + cardId + "/statements/9999-12").andExpect(status().isBadRequest());
    }

    @Test
    void cartoesTemLimitePorContaMesmoComCadastrosSimultaneos() throws Exception {
        ApiClient ana = ApiClient.register(mvc, "Colecionadora");
        long userId = jdbc.queryForObject("select id from users where email = ?", Long.class, ana.email());
        // 25 cartões direto no banco; os 10 pedidos seguintes chegam juntos e só 5 cabem
        for (int i = 0; i < 25; i++) {
            jdbc.update("insert into card (user_id, nickname, brand, closing_day, due_day) values (?, ?, 'VISA', 1, 10)",
                    userId, "Cartão " + i);
        }
        List<Callable<Integer>> tasks = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            String body = "{\"nickname\":\"Novo %d\",\"brand\":\"VISA\",\"closingDay\":1,\"dueDay\":10}".formatted(i);
            tasks.add(() -> ana.post("/api/v1/cards", body).andReturn().getResponse().getStatus());
        }
        List<Integer> results = runAll(tasks);
        assertThat(results).filteredOn(s -> s == 201).hasSize(5);
        assertThat(results).filteredOn(s -> s == 422).hasSize(5);
        assertThat(jdbc.queryForObject("select count(*) from card where user_id = ?", Integer.class, userId)).isEqualTo(30);
        ana.post("/api/v1/cards", "{\"nickname\":\"Mais um\",\"brand\":\"VISA\",\"closingDay\":1,\"dueDay\":10}")
                .andExpect(jsonPath("$.code").value("CARD_LIMIT_REACHED"));
    }

    @Test
    void pessoasERecorrentesTemLimitePorConta() throws Exception {
        ApiClient bia = ApiClient.register(mvc, "Popular");
        long userId = jdbc.queryForObject("select id from users where email = ?", Long.class, bia.email());
        jdbc.update("insert into person (user_id, name) select ?, 'Pessoa ' || g from generate_series(1, 99) g", userId);
        bia.post("/api/v1/people", "{\"name\":\"Mais uma\"}")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PERSON_LIMIT_REACHED"));

        long cardId = ApiClient.id(bia.post("/api/v1/cards", CARD));
        jdbc.update("insert into recurring_charge (card_id, description, start_date, first_month) "
                + "select ?, 'Assinatura ' || g, date '2026-03-10', date '2026-04-01' from generate_series(1, 200) g", cardId);
        bia.post("/api/v1/cards/" + cardId + "/recurring", """
                {"description": "Mais uma", "amount": 10.00, "startDate": "2026-03-10"}""")
                .andExpect(jsonPath("$.code").value("RECURRING_LIMIT_REACHED"));
    }

    private void enableTwoFactor(ApiClient conta) throws Exception {
        conta.post("/api/v1/me/2fa/setup", "{}");
        conta.post("/api/v1/me/2fa/enable", "{\"code\":\"%s\"}".formatted(mailer.lastCode(conta.email())))
                .andExpect(status().isOk());
    }

    private static <T> List<T> runAll(List<Callable<T>> tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(tasks.size());
        try {
            List<T> results = new ArrayList<>();
            for (Future<T> f : pool.invokeAll(tasks)) {
                results.add(f.get());
            }
            return results;
        } finally {
            pool.shutdown();
        }
    }
}
