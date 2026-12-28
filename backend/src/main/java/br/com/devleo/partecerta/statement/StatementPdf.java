package br.com.devleo.partecerta.statement;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.NumberFormat;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

import org.openpdf.text.Document;
import org.openpdf.text.Element;
import org.openpdf.text.Font;
import org.openpdf.text.PageSize;
import org.openpdf.text.Paragraph;
import org.openpdf.text.Phrase;
import org.openpdf.text.Rectangle;
import org.openpdf.text.pdf.ColumnText;
import org.openpdf.text.pdf.PdfPCell;
import org.openpdf.text.pdf.PdfPTable;
import org.openpdf.text.pdf.PdfPageEventHelper;
import org.openpdf.text.pdf.PdfWriter;
import org.springframework.stereotype.Component;

import br.com.devleo.partecerta.statement.StatementDtos.PersonTotal;
import br.com.devleo.partecerta.statement.StatementDtos.StatementItem;
import br.com.devleo.partecerta.statement.StatementDtos.StatementResponse;

/**
 * Relatório em PDF do acerto do mês: total, quanto cada pessoa deve e os lançamentos de cada uma.
 * Usa a Helvetica embutida no próprio PDF (Windows-1252), que cobre os acentos do português.
 */
@Component
public class StatementPdf {

    private static final Locale PT_BR = Locale.forLanguageTag("pt-BR");
    private static final ZoneId BRT = ZoneId.of("America/Sao_Paulo");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy", PT_BR);
    private static final DateTimeFormatter SHORT_DATE = DateTimeFormatter.ofPattern("dd/MM", PT_BR);
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MMMM 'de' yyyy", PT_BR);
    private static final DateTimeFormatter GENERATED = DateTimeFormatter.ofPattern("dd/MM/yyyy 'às' HH:mm", PT_BR);

    private static final int LEFT = Element.ALIGN_LEFT;
    private static final int RIGHT = Element.ALIGN_RIGHT;

    private static final Color INK = new Color(0x17, 0x15, 0x1f);
    private static final Color MUTED = new Color(0x5d, 0x58, 0x66);
    private static final Color LINE = new Color(0xe4, 0xdc, 0xcb);
    private static final Color ZEBRA = new Color(0xf6, 0xf1, 0xe7);
    private static final Color LIME = new Color(0xd4, 0xf5, 0x6b);

    private static final Font BRAND = font(10, Font.BOLD, MUTED);
    private static final Font TITLE = font(22, Font.BOLD, INK);
    private static final Font SUBTITLE = font(10, Font.NORMAL, MUTED);
    private static final Font SECTION = font(13, Font.BOLD, INK);
    private static final Font HEAD = font(8, Font.BOLD, MUTED);
    private static final Font CELL = font(9.5f, Font.NORMAL, INK);
    private static final Font CELL_BOLD = font(9.5f, Font.BOLD, INK);
    private static final Font TOTAL_LABEL = font(10, Font.BOLD, INK);
    private static final Font TOTAL_VALUE = font(20, Font.BOLD, INK);
    private static final Font FOOTER = font(8, Font.NORMAL, MUTED);

    private final Clock clock = Clock.systemUTC();

    /** Na visão geral (todos os cartões), a tabela de lançamentos ganha a coluna do cartão. */
    public byte[] render(StatementResponse statement) {
        boolean allCards = statement.card() == null;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document doc = new Document(PageSize.A4, 42, 42, 42, 54);
        PdfWriter writer = PdfWriter.getInstance(doc, out);
        writer.setPageEvent(new Footer());
        String monthLabel = YearMonth.parse(statement.month()).format(MONTH);
        doc.addTitle("Acerto de " + monthLabel);
        doc.addCreator("Parte Certa");
        doc.open();

        doc.add(new Paragraph("PARTE CERTA", BRAND));
        Paragraph title = new Paragraph("Acerto de " + monthLabel, TITLE);
        title.setSpacingBefore(4);
        doc.add(title);
        doc.add(new Paragraph(scope(statement), SUBTITLE));
        Paragraph generated = new Paragraph("Gerado em " + ZonedDateTime.now(clock.withZone(BRT)).format(GENERATED),
                SUBTITLE);
        generated.setSpacingAfter(16);
        doc.add(generated);

        doc.add(totalBox(statement));

        if (statement.items().isEmpty()) {
            Paragraph empty = new Paragraph("Nenhuma compra cai nesta fatura.", SUBTITLE);
            empty.setSpacingBefore(18);
            doc.add(empty);
        } else {
            addSection(doc, writer, "Quanto cada pessoa deve", peopleTable(statement));
            for (PersonTotal person : statement.people()) {
                List<StatementItem> items = statement.items().stream()
                        .filter(i -> i.shareOf(person.personId()) != null)
                        .toList();
                addSection(doc, writer, displayName(person) + "  ·  " + money(person.total()),
                        itemsTable(items, person.personId(), allCards));
            }
        }
        doc.close();
        return out.toByteArray();
    }

    private static String scope(StatementResponse s) {
        if (s.card() == null) {
            return "Todos os cartões";
        }
        return "Cartão " + s.card().nickname() + "  ·  fecha em " + s.closingDate().format(DATE)
                + "  ·  vence em " + s.dueDate().format(DATE);
    }

    private static PdfPTable totalBox(StatementResponse s) {
        PdfPTable table = new PdfPTable(new float[] {1, 1});
        table.setWidthPercentage(100);
        PdfPCell label = new PdfPCell(new Phrase("Total da fatura\n" + s.items().size() + " lançamento"
                + (s.items().size() == 1 ? "" : "s") + " de " + s.people().size() + " pessoa"
                + (s.people().size() == 1 ? "" : "s"), TOTAL_LABEL));
        PdfPCell value = new PdfPCell(new Phrase(money(s.total()), TOTAL_VALUE));
        value.setHorizontalAlignment(Element.ALIGN_RIGHT);
        for (PdfPCell c : List.of(label, value)) {
            c.setBackgroundColor(LIME);
            c.setBorder(Rectangle.NO_BORDER);
            c.setPadding(14);
            c.setVerticalAlignment(Element.ALIGN_MIDDLE);
            table.addCell(c);
        }
        return table;
    }

    /**
     * Título seguido da tabela. Se o título, o cabeçalho e a primeira linha não couberem juntos no que resta da
     * página, a seção começa na próxima: o título nunca fica sozinho no rodapé.
     */
    private static void addSection(Document doc, PdfWriter writer, String text, PdfPTable table) {
        Paragraph title = new Paragraph(text, SECTION);
        title.setSpacingBefore(20);
        title.setSpacingAfter(8);

        float width = doc.right() - doc.left();
        table.setTotalWidth(width);
        table.calculateHeights(true);
        double titleLines = Math.ceil(ColumnText.getWidth(title) / width);
        double needed = title.getSpacingBefore() + titleLines * title.getTotalLeading() + title.getSpacingAfter()
                + table.getRowHeight(0) + table.getRowHeight(1);
        if (writer.getVerticalPosition(true) - needed < doc.bottom()) {
            doc.newPage();
        }
        doc.add(title);
        doc.add(table);
    }

    private static PdfPTable peopleTable(StatementResponse s) {
        PdfPTable table = table(new float[] {4, 1.6f, 1.2f, 2});
        header(table, new int[] {LEFT, RIGHT, RIGHT, RIGHT}, "PESSOA", "LANÇAMENTOS", "%", "VALOR");
        int row = 0;
        for (PersonTotal p : s.people()) {
            long count = s.items().stream().filter(i -> i.shareOf(p.personId()) != null).count();
            boolean zebra = row++ % 2 == 1;
            cell(table, displayName(p), CELL_BOLD, Element.ALIGN_LEFT, zebra);
            cell(table, String.valueOf(count), CELL, Element.ALIGN_RIGHT, zebra);
            cell(table, share(p.total(), s.total()), CELL, Element.ALIGN_RIGHT, zebra);
            cell(table, money(p.total()), CELL_BOLD, Element.ALIGN_RIGHT, zebra);
        }
        return table;
    }

    /** Compras de uma pessoa. Nas compras divididas, o valor é a parte dela, e a descrição diz com quantos dividiu. */
    private static PdfPTable itemsTable(List<StatementItem> items, Long personId, boolean allCards) {
        PdfPTable table = allCards ? table(new float[] {1.1f, 4.6f, 2, 1.3f, 2}) : table(new float[] {1.1f, 6, 1.3f, 2});
        if (allCards) {
            header(table, new int[] {LEFT, LEFT, LEFT, RIGHT, RIGHT}, "DATA", "DESCRIÇÃO", "CARTÃO", "PARCELA", "VALOR");
        } else {
            header(table, new int[] {LEFT, LEFT, RIGHT, RIGHT}, "DATA", "DESCRIÇÃO", "PARCELA", "VALOR");
        }
        int row = 0;
        for (StatementItem i : items) {
            boolean zebra = row++ % 2 == 1;
            cell(table, date(i.purchaseDate()), CELL, Element.ALIGN_LEFT, zebra);
            int sharedWith = i.shares().size();
            cell(table, sharedWith == 1 ? i.description()
                    : i.description() + "\ndividida entre " + sharedWith + " pessoas ("
                            + (i.recurring() ? "cobrança" : "parcela") + " de " + money(i.amount()) + ")",
                    CELL, Element.ALIGN_LEFT, zebra);
            if (allCards) {
                cell(table, i.card().nickname(), CELL, Element.ALIGN_LEFT, zebra);
            }
            cell(table, installmentLabel(i), CELL, Element.ALIGN_RIGHT, zebra);
            cell(table, money(i.shareOf(personId).amount()), CELL_BOLD, Element.ALIGN_RIGHT, zebra);
        }
        return table;
    }

    /** "à vista", "2/10", "mensal" (recorrente sem prazo) ou "mensal 3/12" (recorrente com prazo). */
    static String installmentLabel(StatementItem i) {
        if (i.recurring()) {
            return i.installmentCount() == 0 ? "mensal" : "mensal " + i.installmentNumber() + "/" + i.installmentCount();
        }
        return i.installmentCount() == 1 ? "à vista" : i.installmentNumber() + "/" + i.installmentCount();
    }

    private static PdfPTable table(float[] widths) {
        PdfPTable table = new PdfPTable(widths);
        table.setWidthPercentage(100);
        table.setHeaderRows(1);
        return table;
    }

    /** {@code aligns}: um por coluna, igual ao alinhamento das células abaixo. */
    private static void header(PdfPTable table, int[] aligns, String... titles) {
        for (int i = 0; i < titles.length; i++) {
            PdfPCell c = new PdfPCell(new Phrase(titles[i], HEAD));
            c.setBorder(Rectangle.BOTTOM);
            c.setBorderColor(INK);
            c.setBorderWidth(1.2f);
            c.setPaddingBottom(6);
            c.setHorizontalAlignment(aligns[i]);
            table.addCell(c);
        }
    }

    private static void cell(PdfPTable table, String text, Font font, int align, boolean zebra) {
        PdfPCell c = new PdfPCell(new Phrase(text, font));
        c.setBorder(Rectangle.BOTTOM);
        c.setBorderColor(LINE);
        c.setPaddingTop(6);
        c.setPaddingBottom(7);
        c.setHorizontalAlignment(align);
        if (zebra) {
            c.setBackgroundColor(ZEBRA);
        }
        table.addCell(c);
    }

    private static String displayName(PersonTotal p) {
        return p.owner() ? p.name() + " (titular)" : p.name();
    }

    private static String money(BigDecimal value) {
        return NumberFormat.getCurrencyInstance(PT_BR).format(value);
    }

    private static String share(BigDecimal part, BigDecimal total) {
        if (total.signum() == 0) {
            return "0%";
        }
        return part.multiply(BigDecimal.valueOf(100)).divide(total, 0, RoundingMode.HALF_UP) + "%";
    }

    private static String date(LocalDate d) {
        return d.getYear() == LocalDate.now(BRT).getYear() ? d.format(SHORT_DATE) : d.format(DATE);
    }

    private static Font font(float size, int style, Color color) {
        return new Font(Font.HELVETICA, size, style, color);
    }

    /** "Parte Certa · página N" no rodapé de cada página. */
    private static final class Footer extends PdfPageEventHelper {

        @Override
        public void onEndPage(PdfWriter writer, Document document) {
            ColumnText.showTextAligned(writer.getDirectContent(), Element.ALIGN_CENTER,
                    new Phrase("Parte Certa  ·  página " + writer.getPageNumber(), FOOTER),
                    (document.left() + document.right()) / 2, document.bottom() - 24, 0);
        }
    }
}
