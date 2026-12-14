package br.com.devleo.partecerta.statement;

import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.Locale;

import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import br.com.devleo.partecerta.security.AuthenticatedUser;
import br.com.devleo.partecerta.common.error.ApiException;
import br.com.devleo.partecerta.statement.StatementDtos.StatementResponse;

/** {@code month} no formato AAAA-MM e se refere ao mês de VENCIMENTO da fatura. */
@RestController
@RequestMapping("/api/v1")
public class StatementController {

    private final StatementService statementService;
    private final StatementPdf statementPdf;

    public StatementController(StatementService statementService, StatementPdf statementPdf) {
        this.statementService = statementService;
        this.statementPdf = statementPdf;
    }

    @GetMapping("/statements/{month}")
    public StatementResponse ofUser(@AuthenticationPrincipal AuthenticatedUser me, @PathVariable String month) {
        return statementService.ofUser(me.id(), parse(month));
    }

    @GetMapping("/cards/{cardId}/statements/{month}")
    public StatementResponse ofCard(@AuthenticationPrincipal AuthenticatedUser me, @PathVariable Long cardId, @PathVariable String month) {
        return statementService.ofCard(me.id(), cardId, parse(month));
    }

    /**
     * O acerto do mês em PDF, para guardar ou mandar para a família. Sem {@code cardId}, junta todos os cartões.
     */
    @GetMapping(value = "/statements/{month}/report.pdf", produces = MediaType.APPLICATION_PDF_VALUE)
    public ResponseEntity<byte[]> report(@AuthenticationPrincipal AuthenticatedUser me, @PathVariable String month,
            @RequestParam(required = false) Long cardId) {
        YearMonth ym = parse(month);
        StatementResponse statement = cardId == null
                ? statementService.ofUser(me.id(), ym)
                : statementService.ofCard(me.id(), cardId, ym);
        String fileName = "acerto-" + ym + (statement.card() == null ? "" : "-" + slug(statement.card().nickname()))
                + ".pdf";
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(fileName, StandardCharsets.UTF_8).build().toString())
                .cacheControl(CacheControl.noStore().cachePrivate())
                .body(statementPdf.render(statement));
    }

    /** "Itaú Black" vira "itau-black". */
    static String slug(String text) {
        String ascii = Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        String slug = ascii.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("(^-|-$)", "");
        return slug.isEmpty() ? "cartao" : slug;
    }

    private static YearMonth parse(String month) {
        try {
            YearMonth parsed = YearMonth.parse(month);
            // fora disso não há fatura possível, e um mês absurdo só faria o servidor calcular à toa
            if (parsed.getYear() < 2000 || parsed.getYear() > 2150) {
                throw new DateTimeParseException("fora do intervalo", month, 0);
            }
            return parsed;
        } catch (DateTimeParseException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_MONTH", "Mês inválido. Use o formato AAAA-MM.");
        }
    }
}
