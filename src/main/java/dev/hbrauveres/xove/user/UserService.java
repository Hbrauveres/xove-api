package dev.hbrauveres.xove.user;

import dev.hbrauveres.xove.config.XoveProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UserService {

    private final UserRepository users;
    private final XoveProperties properties;
    private final Codes codes;

    public UserService(UserRepository users, XoveProperties properties, Codes codes) {
        this.users = users;
        this.properties = properties;
        this.codes = codes;
    }

    /**
     * Called after every successful Google login: creates the user the first time, with
     * Google's name and a new code. After that, signing in never touches the name: it's the
     * person's own. Admins are always members.
     */
    @Transactional
    public User recordGoogleLogin(String googleSubject, String email, String name, String avatarUrl) {
        User user = users.findByGoogleSubject(googleSubject)
                .or(() -> users.findByEmail(User.normalizeEmail(email)))
                .orElseGet(() -> new User(email, NameRules.firstName(name), avatarUrl, newCode()));

        user.linkGoogleAccount(googleSubject);
        user.updateGooglePicture(avatarUrl);
        if (properties.isAdmin(user.getEmail())) {
            user.changeStatus(UserStatus.MEMBER);
        }
        return users.save(user);
    }

    /** Whether this Google account already has a Xovê account (its subject, or its email). */
    @Transactional(readOnly = true)
    public boolean knows(String googleSubject, String email) {
        return users.findByGoogleSubject(googleSubject).isPresent()
                || users.findByEmail(User.normalizeEmail(email)).isPresent();
    }

    /**
     * A code no one has. Checked before the insert, because a refused insert would end the
     * whole sign-in's transaction; the unique index still guards against a race.
     */
    String newCode() {
        String code = codes.draw();
        while (users.existsByCode(code)) {
            code = codes.draw();
        }
        return code;
    }

    public boolean isAdmin(User user) {
        return properties.isAdmin(user.getEmail());
    }
}
