package br.com.devleo.partecerta.recurring;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.hibernate.annotations.BatchSize;

import br.com.devleo.partecerta.card.Card;
import br.com.devleo.partecerta.person.Person;
import br.com.devleo.partecerta.purchase.Shares;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * Cobrança que se repete todo mês no cartão: uma assinatura (sem prazo, até ser encerrada) ou uma mensalidade com
 * prazo ({@code chargeCount} cobranças).
 * <p>
 * As cobranças não são gravadas uma a uma. A de índice {@code k} (0 = a primeira) cai na fatura
 * {@code firstMonth + k}, no dia {@code startDate + k meses}, e vale o preço mais recente do histórico que já
 * estava valendo naquela fatura. Assim, mudar o valor a partir de um mês não mexe nas faturas anteriores.
 */
@Entity
@Table(name = "recurring_charge")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RecurringCharge {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "card_id")
    private Card card;

    @BatchSize(size = 100)
    @ManyToMany(fetch = FetchType.LAZY)
    @JoinTable(name = "recurring_charge_person",
            joinColumns = @JoinColumn(name = "recurring_charge_id"),
            inverseJoinColumns = @JoinColumn(name = "person_id"))
    private Set<Person> people = new HashSet<>();

    private String description;

    private LocalDate startDate;

    /** Sempre o dia 1; use {@link #getFirstYearMonth()}. */
    private LocalDate firstMonth;

    /** Quantidade de cobranças; null = sem prazo. */
    private Integer chargeCount;

    /** Última fatura cobrada, quando foi encerrada (dia 1); null = segue cobrando. */
    private LocalDate endMonth;

    @Column(insertable = false, updatable = false)
    private Instant createdAt;

    @BatchSize(size = 100)
    @OneToMany(mappedBy = "charge", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("fromMonth")
    private List<RecurringPrice> prices = new ArrayList<>();

    public RecurringCharge(Card card, Collection<Person> people, String description, LocalDate startDate,
            YearMonth firstMonth, Integer chargeCount, BigDecimal amount) {
        this.card = card;
        this.people.addAll(people);
        this.description = description;
        this.startDate = startDate;
        this.firstMonth = firstMonth.atDay(1);
        this.chargeCount = chargeCount;
        this.prices.add(new RecurringPrice(this, firstMonth, amount));
    }

    /**
     * Troca os dados da cobrança. Se a primeira fatura mudar, o histórico de valores é ajustado: o valor que estaria
     * valendo na nova primeira fatura passa a começar nela, e as mudanças anteriores a ela somem.
     */
    void update(Card card, Collection<Person> people, String description, LocalDate startDate, YearMonth firstMonth,
            Integer chargeCount) {
        this.card = card;
        this.people.retainAll(people);
        this.people.addAll(people);
        this.description = description;
        this.startDate = startDate;
        this.firstMonth = firstMonth.atDay(1);
        this.chargeCount = chargeCount;

        List<RecurringPrice> sorted = sortedPrices();
        RecurringPrice base = sorted.stream().filter(p -> !p.getFromYearMonth().isAfter(firstMonth))
                .reduce((a, b) -> b).orElse(sorted.getFirst());
        prices.removeIf(p -> p.getFromYearMonth().isBefore(base.getFromYearMonth()));
        base.moveTo(firstMonth);
    }

    /** Novo valor a partir da fatura {@code from} (se já havia uma mudança nesse mês, ela é substituída). */
    void setPrice(YearMonth from, BigDecimal amount) {
        Optional<RecurringPrice> same = prices.stream().filter(p -> p.getFromYearMonth().equals(from)).findFirst();
        if (same.isPresent()) {
            same.get().changeAmount(amount);
        } else {
            prices.add(new RecurringPrice(this, from, amount));
        }
    }

    void removePrice(RecurringPrice price) {
        prices.remove(price);
    }

    /** Encerra a cobrança: {@code lastMonth} é a última fatura cobrada. Null reativa. */
    void end(YearMonth lastMonth) {
        this.endMonth = lastMonth == null ? null : lastMonth.atDay(1);
    }

    public YearMonth getFirstYearMonth() {
        return YearMonth.from(firstMonth);
    }

    public YearMonth getEndYearMonth() {
        return endMonth == null ? null : YearMonth.from(endMonth);
    }

    /** Última fatura com cobrança (pelo prazo ou pelo encerramento, o que vier antes); null = sem fim. */
    public YearMonth getLastYearMonth() {
        YearMonth byCount = chargeCount == null ? null : getFirstYearMonth().plusMonths(chargeCount - 1L);
        YearMonth byEnd = getEndYearMonth();
        if (byCount == null) {
            return byEnd;
        }
        return byEnd == null || byCount.isBefore(byEnd) ? byCount : byEnd;
    }

    public boolean isChargedIn(YearMonth month) {
        YearMonth last = getLastYearMonth();
        return !month.isBefore(getFirstYearMonth()) && (last == null || !month.isAfter(last));
    }

    /** Índice da cobrança que cai em {@code month} (0 = a primeira). */
    public int indexOf(YearMonth month) {
        return (int) ChronoUnit.MONTHS.between(getFirstYearMonth(), month);
    }

    /** Dia da cobrança de índice {@code k} (no fim do mês, o último dia, quando o dia não existe). */
    public LocalDate chargeDate(int k) {
        return startDate.plusMonths(k);
    }

    /** Valor que vale na fatura {@code month}. */
    public BigDecimal amountIn(YearMonth month) {
        return sortedPrices().stream().filter(p -> !p.getFromYearMonth().isAfter(month))
                .reduce((a, b) -> b).orElse(sortedPrices().getFirst()).getAmount();
    }

    /** Histórico de valores, do mais antigo para o mais novo. */
    public List<RecurringPrice> sortedPrices() {
        return prices.stream().sorted(Comparator.comparing(RecurringPrice::getFromYearMonth)).toList();
    }

    /** Quem divide a cobrança, na ordem de {@link Shares#ORDER}. */
    public List<Person> getSharedBy() {
        return people.stream().sorted(Shares.ORDER).toList();
    }

    /**
     * Parte de cada pessoa na cobrança da fatura {@code month}, na ordem de {@link #getSharedBy()}. Como nas
     * parcelas, os centavos que sobram fazem rodízio: começam onde os das cobranças anteriores pararam.
     */
    public List<BigDecimal> sharesIn(YearMonth month) {
        int n = people.size();
        // Soma, das cobranças anteriores, (centavos % n) de cada uma. Entre duas mudanças de valor os centavos
        // são os mesmos, então cada trecho conta de uma vez (meses x sobra): o custo depende do número de
        // mudanças de valor, não de quantos meses se passaram desde a primeira cobrança.
        List<RecurringPrice> sorted = sortedPrices();
        long offset = rotationOffset(sorted.stream().map(RecurringPrice::getFromYearMonth).toList(),
                sorted.stream().map(p -> p.getAmount().movePointRight(2).longValueExact()).toList(),
                getFirstYearMonth(), month, n);
        return Shares.split(amountIn(month), n, (int) offset);
    }

    /**
     * Soma, mod {@code n}, de (centavos % n) das cobranças de {@code first} até o mês anterior a {@code month}.
     * {@code froms} e {@code cents}: o histórico de valores em ordem; antes do primeiro, vale o primeiro.
     */
    static long rotationOffset(List<YearMonth> froms, List<Long> cents, YearMonth first, YearMonth month, int n) {
        long offset = 0;
        for (int i = 0; i < froms.size(); i++) {
            YearMonth from = i == 0 || froms.get(i).isBefore(first) ? first : froms.get(i);
            YearMonth until = i + 1 < froms.size() && froms.get(i + 1).isBefore(month) ? froms.get(i + 1) : month;
            long months = ChronoUnit.MONTHS.between(from, until);
            if (months > 0) {
                offset = (offset + cents.get(i) % n * (months % n)) % n;
            }
        }
        return offset;
    }
}
