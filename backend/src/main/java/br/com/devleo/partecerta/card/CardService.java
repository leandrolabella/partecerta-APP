package br.com.devleo.partecerta.card;

import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import br.com.devleo.partecerta.card.CardDtos.CardRequest;
import br.com.devleo.partecerta.common.error.ApiException;
import br.com.devleo.partecerta.common.text.Names;
import br.com.devleo.partecerta.purchase.PurchaseRepository;
import br.com.devleo.partecerta.recurring.RecurringChargeRepository;
import br.com.devleo.partecerta.user.User;
import br.com.devleo.partecerta.user.UserRepository;

@Service
public class CardService {

    /** Cartões por conta: bem mais que qualquer família usa, e evita que uma conta encha o banco. */
    public static final int MAX_CARDS = 30;

    private final CardRepository cards;
    private final UserRepository users;
    private final PurchaseRepository purchases;
    private final RecurringChargeRepository recurring;

    public CardService(CardRepository cards, UserRepository users, PurchaseRepository purchases,
            RecurringChargeRepository recurring) {
        this.cards = cards;
        this.users = users;
        this.purchases = purchases;
        this.recurring = recurring;
    }

    @Transactional(readOnly = true)
    public List<Card> list(Long userId) {
        requireUser(userId);
        return cards.findAllByUserId(userId);
    }

    @Transactional
    public Card create(Long userId, CardRequest request) {
        requireUser(userId);
        // trava a conta: dois cadastros ao mesmo tempo não passam juntos do limite
        User user = users.lockById(userId).orElseThrow();
        if (cards.countByUserId(userId) >= MAX_CARDS) {
            throw ApiException.unprocessable("CARD_LIMIT_REACHED",
                    "Você chegou ao limite de " + MAX_CARDS + " cartões. Exclua um cartão antigo para cadastrar outro.");
        }
        String nickname = Names.clean(request.nickname());
        requireUniqueNickname(userId, nickname, null);
        return cards.save(new Card(user, nickname, request.brand(), request.closingDay(), request.dueDay()));
    }

    /**
     * Atualiza o cartão. Mudar fechamento/vencimento vale para as compras registradas daqui em diante;
     * as parcelas já lançadas continuam nas faturas em que foram calculadas.
     */
    @Transactional
    public Card update(Long userId, Long cardId, CardRequest request) {
        Card card = get(userId, cardId);
        String nickname = Names.clean(request.nickname());
        requireUniqueNickname(userId, nickname, cardId);
        card.update(nickname, request.brand(), request.closingDay(), request.dueDay());
        return card;
    }

    @Transactional
    public void delete(Long userId, Long cardId) {
        Card card = get(userId, cardId);
        if (purchases.existsByCardId(cardId)) {
            throw ApiException.conflict("CARD_HAS_PURCHASES",
                    "Este cartão tem compras registradas. Remova as compras antes de removê-lo.");
        }
        if (recurring.existsByCardId(cardId)) {
            throw ApiException.conflict("CARD_HAS_RECURRING",
                    "Este cartão tem cobranças recorrentes. Exclua-as antes de remover o cartão.");
        }
        cards.delete(card);
    }

    /** Busca o cartão garantindo que ele pertence ao usuário. */
    @Transactional(readOnly = true)
    public Card get(Long userId, Long cardId) {
        return cards.findByIdAndUserId(cardId, userId)
                .orElseThrow(() -> ApiException.notFound("CARD_NOT_FOUND", "Cartão não encontrado."));
    }

    private User requireUser(Long userId) {
        return users.findById(userId)
                .orElseThrow(() -> ApiException.notFound("USER_NOT_FOUND", "Usuário não encontrado."));
    }

    private void requireUniqueNickname(Long userId, String nickname, Long exceptId) {
        if (cards.existsByNickname(userId, nickname, exceptId)) {
            throw ApiException.conflict("CARD_NICKNAME_IN_USE", "Já existe um cartão com este apelido.");
        }
    }
}
