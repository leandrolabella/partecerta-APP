package br.com.devleo.partecerta.recurring;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;

import org.hibernate.Hibernate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import br.com.devleo.partecerta.card.BillingCycle;
import br.com.devleo.partecerta.card.Card;
import br.com.devleo.partecerta.card.CardService;
import br.com.devleo.partecerta.common.error.ApiException;
import br.com.devleo.partecerta.person.Person;
import br.com.devleo.partecerta.person.PersonService;
import br.com.devleo.partecerta.user.UserRepository;
import br.com.devleo.partecerta.recurring.RecurringDtos.CreateRecurringRequest;
import br.com.devleo.partecerta.recurring.RecurringDtos.EndRequest;
import br.com.devleo.partecerta.recurring.RecurringDtos.PriceRequest;
import br.com.devleo.partecerta.recurring.RecurringDtos.UpdateRecurringRequest;

@Service
public class RecurringService {

    private final RecurringChargeRepository charges;
    private final CardService cardService;
    private final PersonService personService;
    private final UserRepository users;

    public RecurringService(RecurringChargeRepository charges, CardService cardService, PersonService personService,
            UserRepository users) {
        this.users = users;
        this.charges = charges;
        this.cardService = cardService;
        this.personService = personService;
    }

    /** Datas aceitas para a primeira cobrança. Fora disso é erro de digitação, ou abuso. */
    static final LocalDate MIN_START = LocalDate.of(2000, 1, 1);
    static final LocalDate MAX_START = LocalDate.of(2099, 12, 31);

    /** Cobranças recorrentes por conta. */
    static final int MAX_RECURRING = 200;

    /** Mudanças de valor por cobrança: uma por ano por 50 anos já sobra. */
    static final int MAX_PRICES = 120;

    @Transactional
    public RecurringCharge create(Long userId, Long cardId, CreateRecurringRequest request) {
        requireValidStart(request.startDate());
        Card card = cardService.get(userId, cardId);
        users.lockById(userId);
        if (charges.countByUserId(userId) >= MAX_RECURRING) {
            throw ApiException.unprocessable("RECURRING_LIMIT_REACHED",
                    "Você chegou ao limite de " + MAX_RECURRING + " cobranças recorrentes. Exclua as que já acabaram para criar outra.");
        }
        List<Person> people = resolvePeople(userId, request.personIds());
        requireSplittable(request.amount(), people.size());
        RecurringCharge charge = new RecurringCharge(card, people, request.description().trim(), request.startDate(),
                firstMonth(card, request.startDate()), request.chargeCount(), request.amount());
        return initialized(charges.save(charge));
    }

    /** Edita os dados (até o cartão). As faturas em que cai cada cobrança são recalculadas. */
    @Transactional
    public RecurringCharge update(Long userId, Long id, UpdateRecurringRequest request) {
        requireValidStart(request.startDate());
        RecurringCharge charge = get(userId, id);
        Card card = cardService.get(userId, request.cardId());
        List<Person> people = resolvePeople(userId, request.personIds());
        charge.getPrices().forEach(p -> requireSplittable(p.getAmount(), people.size()));
        YearMonth first = firstMonth(card, request.startDate());
        YearMonth end = charge.getEndYearMonth();
        if (end != null && end.isBefore(first)) {
            throw ApiException.unprocessable("END_BEFORE_START",
                    "Esta cobrança foi encerrada antes da nova primeira cobrança. Reative-a antes de mudar a data.");
        }
        charge.update(card, people, request.description().trim(), request.startDate(), first, request.chargeCount());
        return charge;
    }

    /** Muda o valor a partir de uma fatura, sem mexer nas anteriores. */
    @Transactional
    public RecurringCharge setPrice(Long userId, Long id, PriceRequest request) {
        RecurringCharge charge = get(userId, id);
        YearMonth from = YearMonth.parse(request.fromMonth());
        if (from.isBefore(charge.getFirstYearMonth())) {
            throw ApiException.unprocessable("PRICE_BEFORE_START",
                    "O novo valor precisa começar na fatura da primeira cobrança ou depois dela.");
        }
        requireWithinTerm(charge, from);
        boolean replaces = charge.getPrices().stream().anyMatch(p -> p.getFromYearMonth().equals(from));
        if (!replaces && charge.getPrices().size() >= MAX_PRICES) {
            throw ApiException.unprocessable("TOO_MANY_PRICES",
                    "Esta cobrança já tem " + MAX_PRICES + " mudanças de valor. Remova alguma antes de criar outra.");
        }
        requireSplittable(request.amount(), charge.getPeople().size());
        charge.setPrice(from, request.amount());
        return charge;
    }

    /** Desfaz uma mudança de valor. O valor inicial não pode ser removido (mude-o com {@link #setPrice}). */
    @Transactional
    public RecurringCharge removePrice(Long userId, Long id, Long priceId) {
        RecurringCharge charge = get(userId, id);
        RecurringPrice price = charge.getPrices().stream().filter(p -> p.getId().equals(priceId)).findFirst()
                .orElseThrow(() -> ApiException.notFound("PRICE_NOT_FOUND", "Mudança de valor não encontrada."));
        if (price.getFromYearMonth().equals(charge.getFirstYearMonth())) {
            throw ApiException.unprocessable("FIRST_PRICE",
                    "O valor inicial não pode ser removido. Para corrigi-lo, informe um novo valor a partir da primeira fatura.");
        }
        charge.removePrice(price);
        return charge;
    }

    /** Encerra (cancela) a cobrança depois da fatura {@code lastMonth}, ou reativa quando vem vazio. */
    @Transactional
    public RecurringCharge end(Long userId, Long id, EndRequest request) {
        RecurringCharge charge = get(userId, id);
        YearMonth last = request.lastMonth() == null ? null : YearMonth.parse(request.lastMonth());
        if (last != null && last.isBefore(charge.getFirstYearMonth())) {
            throw ApiException.unprocessable("END_BEFORE_START",
                    "A última cobrança não pode ser antes da primeira. Se ela nunca foi cobrada, exclua a recorrência.");
        }
        if (last != null) {
            requireWithinTerm(charge, last);
        }
        charge.end(last);
        return charge;
    }

    @Transactional
    public void delete(Long userId, Long id) {
        charges.delete(get(userId, id));
    }

    @Transactional(readOnly = true)
    public List<RecurringCharge> list(Long userId) {
        return initialized(charges.findAllByUserId(userId));
    }

    @Transactional(readOnly = true)
    public RecurringCharge get(Long userId, Long id) {
        return initialized(charges.findByIdAndUserId(id, userId)
                .orElseThrow(() -> ApiException.notFound("RECURRING_NOT_FOUND", "Cobrança recorrente não encontrada.")));
    }

    /** Cobranças que caem na fatura {@code month} de um cartão. */
    @Transactional(readOnly = true)
    public List<RecurringCharge> chargedInCard(Long userId, Long cardId, YearMonth month) {
        return chargedIn(charges.findCandidatesOfCard(userId, cardId, month.atDay(1)), month);
    }

    /** Cobranças que caem nas faturas do usuário que vencem em {@code month}. */
    @Transactional(readOnly = true)
    public List<RecurringCharge> chargedInUser(Long userId, YearMonth month) {
        return chargedIn(charges.findCandidatesOfUser(userId, month.atDay(1)), month);
    }

    private static List<RecurringCharge> chargedIn(List<RecurringCharge> candidates, YearMonth month) {
        return initialized(candidates.stream().filter(r -> r.isChargedIn(month)).toList());
    }

    private static YearMonth firstMonth(Card card, LocalDate startDate) {
        return BillingCycle.statementMonthFor(startDate, card.getClosingDay(), card.getDueDay());
    }

    /** Cada pessoa precisa de pelo menos 1 centavo por cobrança. */
    private static void requireValidStart(LocalDate startDate) {
        if (startDate.isBefore(MIN_START) || startDate.isAfter(MAX_START)) {
            throw ApiException.unprocessable("INVALID_START_DATE", "A data da primeira cobrança precisa estar entre "
                    + MIN_START.getYear() + " e " + MAX_START.getYear() + ".");
        }
    }

    /** Um mês de valor ou de encerramento não pode passar do prazo máximo (50 anos) desde a primeira cobrança. */
    private static void requireWithinTerm(RecurringCharge charge, YearMonth month) {
        if (month.isAfter(charge.getFirstYearMonth().plusMonths(RecurringDtos.MAX_CHARGES - 1L))) {
            throw ApiException.unprocessable("MONTH_TOO_FAR",
                    "O mês informado passa de 50 anos depois da primeira cobrança.");
        }
    }

    private static void requireSplittable(BigDecimal amount, int people) {
        if (amount.movePointRight(2).longValue() < people) {
            throw ApiException.unprocessable("AMOUNT_TOO_SMALL",
                    "O valor é pequeno demais para dividir entre " + people + " pessoas.");
        }
    }

    private List<Person> resolvePeople(Long userId, Collection<Long> personIds) {
        if (personIds == null || personIds.isEmpty()) {
            return List.of(personService.getOwner(userId));
        }
        return new LinkedHashSet<>(personIds).stream().map(id -> personService.get(userId, id)).toList();
    }

    private static RecurringCharge initialized(RecurringCharge charge) {
        Hibernate.initialize(charge.getPeople());
        Hibernate.initialize(charge.getPrices());
        return charge;
    }

    private static List<RecurringCharge> initialized(List<RecurringCharge> list) {
        list.forEach(RecurringService::initialized);
        return list;
    }
}
