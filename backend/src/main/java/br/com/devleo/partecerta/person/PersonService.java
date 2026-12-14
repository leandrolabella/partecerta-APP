package br.com.devleo.partecerta.person;

import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import br.com.devleo.partecerta.common.error.ApiException;
import br.com.devleo.partecerta.common.text.Names;
import br.com.devleo.partecerta.purchase.PurchaseRepository;
import br.com.devleo.partecerta.recurring.RecurringChargeRepository;
import br.com.devleo.partecerta.user.User;
import br.com.devleo.partecerta.user.UserRepository;

@Service
public class PersonService {

    /** Pessoas por conta (contando você). */
    public static final int MAX_PEOPLE = 100;

    private final PersonRepository people;
    private final UserRepository users;
    private final PurchaseRepository purchases;
    private final RecurringChargeRepository recurring;

    public PersonService(PersonRepository people, UserRepository users, PurchaseRepository purchases,
            RecurringChargeRepository recurring) {
        this.people = people;
        this.users = users;
        this.purchases = purchases;
        this.recurring = recurring;
    }

    @Transactional
    public void createOwner(User user) {
        people.save(new Person(user, user.getName(), true));
    }

    @Transactional(readOnly = true)
    public List<Person> list(Long userId) {
        requireUser(userId);
        return people.findAllByUserId(userId);
    }

    @Transactional
    public Person create(Long userId, String name) {
        requireUser(userId);
        User user = users.lockById(userId).orElseThrow();
        if (people.countByUserId(userId) >= MAX_PEOPLE) {
            throw ApiException.unprocessable("PERSON_LIMIT_REACHED",
                    "Você chegou ao limite de " + MAX_PEOPLE + " pessoas. Exclua alguém que não usa mais o cartão para adicionar outra.");
        }
        String trimmed = Names.clean(name);
        requireUniqueName(userId, trimmed, null);
        return people.save(new Person(user, trimmed, false));
    }

    @Transactional
    public Person rename(Long userId, Long personId, String name) {
        Person person = get(userId, personId);
        String trimmed = Names.clean(name);
        requireUniqueName(userId, trimmed, personId);
        person.rename(trimmed);
        return person;
    }

    @Transactional
    public void delete(Long userId, Long personId) {
        Person person = get(userId, personId);
        if (person.isOwner()) {
            throw ApiException.unprocessable("OWNER_NOT_DELETABLE", "Você não pode remover a si mesmo da lista de pessoas.");
        }
        if (purchases.existsByPersonId(personId)) {
            throw ApiException.conflict("PERSON_HAS_PURCHASES",
                    "Esta pessoa tem compras registradas. Remova as compras antes de removê-la.");
        }
        if (recurring.existsByPersonId(personId)) {
            throw ApiException.conflict("PERSON_HAS_RECURRING",
                    "Esta pessoa participa de cobranças recorrentes. Tire-a delas antes de removê-la.");
        }
        people.delete(person);
    }

    /** A pessoa que representa o próprio usuário. */
    @Transactional(readOnly = true)
    public Person getOwner(Long userId) {
        return people.findByUserIdAndOwnerTrue(userId)
                .orElseThrow(() -> ApiException.notFound("PERSON_NOT_FOUND", "Pessoa não encontrada."));
    }

    /** Busca a pessoa garantindo que ela pertence ao usuário. */
    @Transactional(readOnly = true)
    public Person get(Long userId, Long personId) {
        return people.findByIdAndUserId(personId, userId)
                .orElseThrow(() -> ApiException.notFound("PERSON_NOT_FOUND", "Pessoa não encontrada."));
    }

    private User requireUser(Long userId) {
        return users.findById(userId)
                .orElseThrow(() -> ApiException.notFound("USER_NOT_FOUND", "Usuário não encontrado."));
    }

    private void requireUniqueName(Long userId, String name, Long exceptId) {
        if (people.existsByName(userId, name, exceptId)) {
            throw ApiException.conflict("PERSON_NAME_IN_USE", "Já existe uma pessoa com este nome.");
        }
    }
}
