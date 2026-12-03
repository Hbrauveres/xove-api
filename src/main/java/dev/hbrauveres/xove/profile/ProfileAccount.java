package dev.hbrauveres.xove.profile;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.util.UUID;

/** One "Find me on" account: one per network, in the owner's order. */
@Entity
@Table(name = "profile_accounts")
@IdClass(ProfileAccount.Key.class)
public class ProfileAccount {

    @Id
    @Column(name = "user_id")
    private UUID userId;

    @Id
    @Enumerated(EnumType.STRING)
    private Network network;

    @Column(nullable = false)
    private String handle;

    private String url;

    @Column(nullable = false)
    private short position;

    protected ProfileAccount() {
        // required by JPA
    }

    ProfileAccount(UUID userId, Network network, String handle, String url, int position) {
        this.userId = userId;
        this.network = network;
        this.handle = handle;
        this.url = url;
        this.position = (short) position;
    }

    AccountView view() {
        return new AccountView(network, handle, url);
    }

    record Key(UUID userId, Network network) implements Serializable {
    }
}
