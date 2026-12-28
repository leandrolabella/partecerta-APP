package br.com.devleo.partecerta.statement;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.openpdf.text.pdf.PdfReader;
import org.openpdf.text.pdf.parser.PdfTextExtractor;

import br.com.devleo.partecerta.statement.StatementDtos.CardSummary;
import br.com.devleo.partecerta.statement.StatementDtos.ItemShare;
import br.com.devleo.partecerta.statement.StatementDtos.PersonTotal;
import br.com.devleo.partecerta.statement.StatementDtos.StatementItem;
import br.com.devleo.partecerta.statement.StatementDtos.StatementResponse;

/** Quebra de página do PDF do acerto. */
class StatementPdfTest {

    private static final CardSummary CARD = new CardSummary(1L, "Nubank");

    /** Varia a quantidade de pessoas e o tamanho das descrições para o título cair em várias alturas da página. */
    @Test
    void oNomeDaPessoaFicaNaMesmaPaginaDaPrimeiraCompraDela() throws Exception {
        for (String extra : List.of("", " com uma descrição bem comprida que precisa de duas linhas na tabela")) {
            for (int people = 1; people <= 45; people++) {
                List<String> pages = pages(new StatementPdf().render(statement(people, extra)));
                for (int p = 1; p <= people; p++) {
                    String title = "Pessoa" + p + "x · ";
                    String purchase = "Compra" + p + "x";
                    List<String> withTitle = pages.stream().filter(t -> t.contains(title)).toList();
                    assertThat(withTitle).as("título da pessoa %d de %d", p, people).hasSize(1);
                    assertThat(withTitle.getFirst()).as("pessoa %d de %d", p, people).contains(purchase);
                }
            }
        }
    }

    private static StatementResponse statement(int count, String extra) {
        List<PersonTotal> people = new ArrayList<>();
        List<StatementItem> items = new ArrayList<>();
        for (long p = 1; p <= count; p++) {
            String name = "Pessoa" + p + "x";
            people.add(new PersonTotal(p, name, false, BigDecimal.TEN));
            items.add(new StatementItem(p, null, CARD, "Compra" + p + "x" + extra, LocalDate.of(2026, 3, 10), 1, 1,
                    BigDecimal.TEN, false, List.of(new ItemShare(p, name, false, BigDecimal.TEN))));
        }
        return new StatementResponse("2026-04", null, null, null, BigDecimal.TEN.multiply(BigDecimal.valueOf(count)),
                people, items);
    }

    private static List<String> pages(byte[] pdf) throws Exception {
        try (PdfReader reader = new PdfReader(pdf)) {
            PdfTextExtractor extractor = new PdfTextExtractor(reader);
            List<String> pages = new ArrayList<>();
            for (int page = 1; page <= reader.getNumberOfPages(); page++) {
                pages.add(extractor.getTextFromPage(page).replaceAll("[\\s\\u00a0]+", " "));
            }
            return pages;
        }
    }
}
