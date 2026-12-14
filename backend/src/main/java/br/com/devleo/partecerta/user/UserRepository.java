package br.com.devleo.partecerta.user;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import jakarta.persistence.LockModeType;

public interface UserRepository extends JpaRepository<User, Long> {

    boolean existsByEmail(String email);

    Optional<User> findByEmail(String email);

    /**
     * Trava a linha do usuário até o fim da transação. Serializa as operações de uma conta que contam
     * tentativas ou cotas (códigos, comprovantes): duas requisições ao mesmo tempo não leem o mesmo contador.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.id = :id")
    Optional<User> lockById(Long id);

    @Query("select u.credentialsVersion from User u where u.id = :id")
    Optional<Integer> findCredentialsVersion(Long id);

    @Query("select u.credentialsVersion from User u where u.email = :email")
    Optional<Integer> findCredentialsVersionByEmail(String email);
}
