package br.com.devleo.partecerta.user;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import br.com.devleo.partecerta.common.error.ApiException;
import br.com.devleo.partecerta.common.text.Names;
import br.com.devleo.partecerta.person.PersonService;

@Service
public class UserService {

    private final UserRepository users;
    private final PersonService personService;

    public UserService(UserRepository users, PersonService personService) {
        this.users = users;
        this.personService = personService;
    }

    /** Cria o usuário e já cadastra ele mesmo como a pessoa "dona" (para as compras que ele próprio fizer). */
    @Transactional
    public User create(String name, String email, String passwordHash) {
        String normalized = User.normalizeEmail(email);
        if (users.existsByEmail(normalized)) {
            throw ApiException.conflict("EMAIL_IN_USE", "Já existe uma conta com este e-mail.");
        }
        User user = users.save(new User(Names.clean(name), normalized, passwordHash));
        personService.createOwner(user);
        return user;
    }

    @Transactional(readOnly = true)
    public java.util.Optional<User> findByEmail(String email) {
        return users.findByEmail(User.normalizeEmail(email));
    }

    @Transactional(readOnly = true)
    public java.util.Optional<Integer> findCredentialsVersion(String email) {
        return users.findCredentialsVersionByEmail(User.normalizeEmail(email));
    }

    @Transactional(readOnly = true)
    public User get(Long id) {
        return users.findById(id)
                .orElseThrow(() -> ApiException.notFound("USER_NOT_FOUND", "Usuário não encontrado."));
    }
}
