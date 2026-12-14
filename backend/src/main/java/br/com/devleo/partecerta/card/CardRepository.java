package br.com.devleo.partecerta.card;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface CardRepository extends JpaRepository<Card, Long> {

    long countByUserId(Long userId);

    @Query("select c from Card c where c.user.id = :userId order by lower(c.nickname)")
    List<Card> findAllByUserId(Long userId);

    Optional<Card> findByIdAndUserId(Long id, Long userId);

    @Query("""
            select count(c) > 0 from Card c
            where c.user.id = :userId and lower(c.nickname) = lower(:nickname) and (:exceptId is null or c.id <> :exceptId)
            """)
    boolean existsByNickname(Long userId, String nickname, Long exceptId);
}
