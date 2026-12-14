package br.com.devleo.partecerta.user;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** Dono da conta: quem tem os cartões e empresta para outras pessoas. */
@Entity
@Table(name = "users")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String name;

    private String email;

    private String passwordHash;

    /** Verificação em duas etapas: pede um código enviado por e-mail a cada login. */
    private boolean twoFactorEnabled;

    /** Sobe a cada troca de senha e ativação das duas etapas: os logins de antes deixam de valer. */
    private int credentialsVersion;

    @Column(insertable = false, updatable = false)
    private Instant createdAt;

    public User(String name, String email, String passwordHash) {
        this.name = name;
        this.email = email;
        this.passwordHash = passwordHash;
    }

    public static String normalizeEmail(String email) {
        return email.trim().toLowerCase(java.util.Locale.ROOT);
    }

    public void changePassword(String passwordHash) {
        this.passwordHash = passwordHash;
        credentialsVersion++;
    }

    public void enableTwoFactor() {
        this.twoFactorEnabled = true;
        credentialsVersion++;
    }

    public void disableTwoFactor() {
        this.twoFactorEnabled = false;
    }
}
