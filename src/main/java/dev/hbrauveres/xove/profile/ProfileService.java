package dev.hbrauveres.xove.profile;

import dev.hbrauveres.xove.user.Codes;
import dev.hbrauveres.xove.user.NameKeys;
import dev.hbrauveres.xove.user.NameRules;
import dev.hbrauveres.xove.events.EventPublisher;
import dev.hbrauveres.xove.events.RoomEvents;
import dev.hbrauveres.xove.events.Audience;
import dev.hbrauveres.xove.events.XoveEvent;
import dev.hbrauveres.xove.inside.LiveRooms;
import dev.hbrauveres.xove.user.Founders;
import dev.hbrauveres.xove.user.ImageAddress;
import dev.hbrauveres.xove.user.PeopleDirectory;
import dev.hbrauveres.xove.user.User;
import dev.hbrauveres.xove.user.UserRepository;
import dev.hbrauveres.xove.user.UserService;
import dev.hbrauveres.xove.user.UserStatus;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/** Profiles: reading a member's, changing your own (name, About, accounts), hiding previous names. */
@Service
public class ProfileService {

    static final int NAME_CHANGES = 3;
    static final Duration NAME_WINDOW = Duration.ofMinutes(30);
    static final int PREVIOUS_NAMES = 5;
    static final int MAX_ACCOUNTS = 8;
    public static final String NO_ONE = "No one has this code";
    static final int SEARCH_MIN = 2;
    static final int SEARCH_RESULTS = 20;
    /** How many originals of each kind a person keeps (workspace spec 0312). */
    static final int RECENT_IMAGES = 6;

    private final UserRepository users;
    private final NameChangeRepository nameChanges;
    private final ProfileAccountRepository accounts;
    private final ProfileImageRepository images;
    private final ProfileOriginalRepository originals;
    private final Codes codes;
    private final PeopleDirectory people;
    private final Clock clock;
    private final EventPublisher events;
    private final RoomEvents room;
    private final LiveRooms rooms;
    private final UserService userService;
    private final TransactionTemplate saving;
    private final Founders founders;

    public ProfileService(UserRepository users, NameChangeRepository nameChanges, ProfileAccountRepository accounts,
                          ProfileImageRepository images, ProfileOriginalRepository originals,
                          PeopleDirectory people, Clock clock, EventPublisher events, RoomEvents room,
                          LiveRooms rooms, Codes codes, UserService userService, TransactionTemplate saving,
                          Founders founders) {
        this.founders = founders;
        this.userService = userService;
        this.saving = saving;
        this.originals = originals;
        this.codes = codes;
        this.events = events;
        this.room = room;
        this.rooms = rooms;
        this.images = images;
        this.users = users;
        this.nameChanges = nameChanges;
        this.accounts = accounts;
        this.people = people;
        this.clock = clock;
    }

    /** A member's profile; a code that's no member's is "no one", so it reveals nothing. */
    @Transactional(readOnly = true)
    public ProfileView profileOf(String typedCode, boolean forAdmin) {
        User person = Codes.read(typedCode).flatMap(users::findByCode)
                .filter(u -> u.getStatus() == UserStatus.MEMBER)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, NO_ONE));
        return view(person, forAdmin);
    }

    @Transactional(readOnly = true)
    public MyProfileView mine(User me) {
        return withLimit(me, view(me, false));
    }

    /**
     * "Set up your profile"'s Continue (workspace spec 0296): the first name, under the profile's rules, is free:
     * Google's name isn't kept as a previous name and it doesn't count toward the renames. Once only.
     */
    @Transactional
    public void setUp(User me, String name) {
        if (me.isSetUp()) {
            throw new SetUpDoneException();
        }
        String chosen = NameRules.name(name);
        boolean renamed = !chosen.equals(me.getName());
        me.rename(chosen);
        me.finishSetUp(clock.instant());
        users.save(me);
        if (renamed) {
            afterCommit(() -> {
                people.renamed(me.getCode(), chosen);
                roomsShow(me);
            });
            told(me);
        }
    }

    @Transactional
    public MyProfileView save(User me, ProfileUpdate update) {
        String name = NameRules.name(update.name());
        String about = NameRules.about(update.about());
        List<ProfileAccount> kept = accountsOf(me, update.accounts());

        if (!name.equals(me.getName())) {
            rename(me, name);
        }
        me.describe(about);
        users.save(me);
        replaceAccounts(me, kept);
        told(me);
        return mine(me);
    }

    private void replaceAccounts(User me, List<ProfileAccount> kept) {
        accounts.deleteAllOf(me.getId());
        accounts.saveAll(kept);
    }

    /**
     * Everything that's changed, in one step (workspace #436). The files are read and cut before anyone's row is
     * held: that can take seconds, and a save that fails afterwards has kept nothing.
     *
     * @param picture the new picture's file, or null
     * @param banner  the new banner's, or null
     * @throws FieldRefused when something can't be saved: then nothing was
     */
    public MyProfileView saveAll(User me, ProfileChange change, byte[] picture, byte[] banner) {
        if (change.name() != null) {
            FieldRefused.checking("name", () -> NameRules.name(change.name()));
        }
        if (change.about() != null) {
            FieldRefused.checking("about", () -> NameRules.about(change.about()));
        }
        if (change.accounts() != null) {
            FieldRefused.checking("accounts", () -> accountsOf(me, change.accounts()));
        }
        NewImage newPicture = FieldRefused.reading("picture", () -> ready(me, ImageKind.PICTURE, change.picture(), picture));
        NewImage newBanner = FieldRefused.reading("banner", () -> ready(me, ImageKind.BANNER, change.banner(), banner));
        return saving.execute(status -> {
            // As they are now: reading the files took a while, and someone may have taken them out of Xovê.
            User person = users.hold(me.getId()).filter(u -> u.getStatus() == UserStatus.MEMBER)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Members only"));
            String name = change.name() == null ? person.getName() : NameRules.name(change.name());
            if (!name.equals(person.getName())) {
                FieldRefused.checking("name", () -> rename(person, name));
            }
            if (change.about() != null) {
                person.describe(NameRules.about(change.about()));
            }
            FieldRefused.checking("picture", () -> put(person, ImageKind.PICTURE, newPicture));
            FieldRefused.checking("banner", () -> put(person, ImageKind.BANNER, newBanner));
            if (change.bannerLook() != null) {
                FieldRefused.checking("bannerLook", () -> look(person, change.bannerLook()));
            }
            users.save(person);
            if (change.accounts() != null) {
                replaceAccounts(person, accountsOf(person, change.accounts()));
            }
            told(person);
            return mine(person);
        });
    }

    /** Null for an image that stays. */
    private NewImage ready(User me, ImageKind kind, ProfileChange.Image image, byte[] upload) {
        boolean sent = upload != null;
        if (image == null && !sent) {
            return null;
        }
        boolean removed = image != null && Boolean.TRUE.equals(image.remove());
        boolean again = image != null && image.original() != null;
        int ways = (sent ? 1 : 0) + (removed ? 1 : 0) + (again ? 1 : 0);
        if (ways != 1 || (image == null || image.crop() == null) != removed) {
            throw new ImageCrop.Refused("Send a file and its crop, or one of your photos and its crop, or remove.");
        }
        if (removed) {
            return NewImage.NONE;
        }
        return sent ? NewImage.from(upload, image.crop(), kind)
                : NewImage.again(originalOf(me, kind, image.original()), image.crop(), kind);
    }

    private void put(User me, ImageKind kind, NewImage image) {
        if (image == null) {
            return;
        }
        if (image.cut() == null) {
            images.deleteById(new ProfileImage.Key(me.getId(), kind));
            setVersion(me, kind, 0);
        } else if (image.fresh() != null) {
            keep(me, kind, image.fresh(), image.crop(), image.cut());
        } else {
            // Asked again: it may have been forgotten since.
            cut(me, kind, originalOf(me, kind, image.code()), image.crop(), image.cut());
        }
    }

    /** Hides every previous entry with that name; it stays for admins. */
    @Transactional
    public MyProfileView hide(User me, String name) {
        nameChanges.findByUserIdAndHiddenFalse(me.getId()).stream()
                .filter(change -> change.getName().equals(name))
                .forEach(NameChange::hide);
        told(me);
        return mine(me);
    }

    @Transactional
    public MyProfileView hideAll(User me) {
        nameChanges.findByUserIdAndHiddenFalse(me.getId()).forEach(NameChange::hide);
        told(me);
        return mine(me);
    }

    /**
     * What my banner shows, the picture or the colours, and the colours kept for it; checked first,
     * and refused whole when a rule is broken (workspace spec 0291).
     */
    @Transactional
    public MyProfileView saveBannerLook(User me, BannerLook look) {
        look(me, look);
        users.save(me);
        told(me);
        return mine(me);
    }

    private void look(User me, BannerLook look) {
        BannerColours kept = BannerColoursJson.read(me.getBannerColours());
        BannerCheck.check(look, kept, me.getBannerVersion() > 0);
        if (look.pixels() != null) {
            me.bannerPixels(look.pixels());
        }
        if (!look.onlyPixels()) {
            BannerColours colours = look.colours() != null ? look.colours() : kept;
            me.bannerLook(BannerColoursJson.write(colours), look.shows());
        }
    }

    /**
     * A new picture or banner. With a crop, the photo of any size is kept as an original and the
     * image is cut from it; without one, as today, an image already cut to the kind's size is
     * taken whole, and is its own original (workspace spec 0312).
     */
    @Transactional
    public MyProfileView upload(User me, ImageKind kind, byte[] upload, ImageCrop crop) {
        if (crop == null) {
            ImageCheck.Encoded image = ImageCheck.check(upload, kind);
            var original = new ImageCheck.Original(image, kind.width, kind.height, null, kind.width, kind.height);
            keep(me, kind, original, ImageCrop.whole(kind.width, kind.height), image);
        } else {
            NewImage image = NewImage.from(upload, crop, kind);
            keep(me, kind, image.fresh(), image.crop(), image.cut());
        }
        told(me);
        return mine(me);
    }

    private void keep(User me, ImageKind kind, ImageCheck.Original original, ImageCrop crop,
                      ImageCheck.Encoded image) {
        ProfileOriginal kept = originals.save(new ProfileOriginal(newCode(), me.getId(), kind, original, crop, image, next(me, kind)));
        keepRecent(me, kind);
        show(me, kind, image, kept.getId());
    }

    /** The image cut again, from one of my originals at a new crop; that original moves first. */
    @Transactional
    public MyProfileView cutFrom(User me, ImageKind kind, String originalCode, ImageCrop crop) {
        ProfileOriginal original = originalOf(me, kind, originalCode);
        cut(me, kind, original, crop, NewImage.again(original, crop, kind).cut());
        told(me);
        return mine(me);
    }

    private void cut(User me, ImageKind kind, ProfileOriginal original, ImageCrop crop, ImageCheck.Encoded image) {
        original.recut(crop, image, next(me, kind));
        show(me, kind, image, original.getId());
    }

    /** My originals of one kind, newest first, and which one today's image was cut from. */
    @Transactional(readOnly = true)
    public List<RecentImage> recent(User me, ImageKind kind) {
        UUID inUse = inUse(me, kind);
        String base = "/api/me/" + kind.path() + "/originals/";
        return originals.recent(me.getId(), kind).stream()
                .map(row -> new RecentImage(row.code(), row.width(), row.height(),
                        new ImageCrop(row.x(), row.y(), row.w(), row.h()), row.id().equals(inUse),
                        base + row.code(), base + row.code() + "/cut?v=" + row.cutVersion()))
                .toList();
    }

    /** One of my originals; anyone else's is "not found". */
    @Transactional(readOnly = true)
    public ProfileOriginal originalOf(User me, ImageKind kind, String typedCode) {
        return Codes.read(typedCode).flatMap(code -> originals.findByCodeAndUserIdAndKind(code, me.getId(), kind))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No such image"));
    }

    /** Forgets one of my originals for good; not the one in use (Remove comes first). */
    @Transactional
    public void forget(User me, ImageKind kind, String code) {
        OriginalRow original = Codes.read(code).flatMap(c -> originals.row(c, me.getId(), kind))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No such image"));
        if (original.id().equals(inUse(me, kind))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "That image is in use: remove it first.");
        }
        originals.deleteRow(original.id());
    }

    private void show(User me, ImageKind kind, ImageCheck.Encoded image, UUID originalId) {
        int version = versionOf(me, kind) + 1;
        images.save(new ProfileImage(me.getId(), kind, image, originalId, version));
        setVersion(me, kind, version);
    }

    private UUID inUse(User me, ImageKind kind) {
        return images.findById(new ProfileImage.Key(me.getId(), kind))
                .flatMap(image -> image.originalAt(versionOf(me, kind)))
                .orElse(null);
    }

    /** A fresh code, drawn again in the rare case it's taken. */
    private String newCode() {
        String code = codes.draw();
        while (originals.existsByCode(code)) {
            code = codes.draw();
        }
        return code;
    }

    /** Now, or just after the newest, so the order of the list never ties. */
    private Instant next(User me, ImageKind kind) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        return originals.recent(me.getId(), kind).stream().findFirst()
                .map(OriginalRow::usedAt)
                .filter(newest -> !now.isAfter(newest))
                .map(newest -> newest.plus(1, ChronoUnit.MICROS))
                .orElse(now);
    }

    /** Past {@link #RECENT_IMAGES}, the oldest go. */
    private void keepRecent(User me, ImageKind kind) {
        originals.flush();
        List<OriginalRow> all = originals.recent(me.getId(), kind);
        all.stream().skip(RECENT_IMAGES).forEach(row -> originals.deleteRow(row.id()));
    }

    /** Back to the initial on the person's hue (or the hue, darker, for the banner). */
    @Transactional
    public MyProfileView remove(User me, ImageKind kind) {
        images.deleteById(new ProfileImage.Key(me.getId(), kind));
        setVersion(me, kind, 0);
        told(me);
        return mine(me);
    }

    /** Members by a whole code, or by a name (from 2 characters, any case or accent), 20 at most. */
    @Transactional(readOnly = true)
    public List<PersonResult> search(String typed) {
        String text = typed == null ? "" : typed.strip();
        var byCode = Codes.read(text).flatMap(users::findByCode).filter(u -> u.getStatus() == UserStatus.MEMBER);
        if (byCode.isPresent()) {
            return List.of(result(byCode.get()));
        }
        String key = NameKeys.of(text);
        if (NameRules.length(key) < SEARCH_MIN) {
            return List.of();
        }
        String escaped = key.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        return users.findMembersNamed(escaped, PageRequest.of(0, SEARCH_RESULTS)).stream().map(this::result).toList();
    }

    private PersonResult result(User person) {
        return new PersonResult(person.getCode(), person.getName(),
                ImageAddress.of(person.getCode(), "picture", person.getPictureVersion()));
    }

    /** A member's picture or banner, to members; empty when there's none. */
    @Transactional(readOnly = true)
    public java.util.Optional<ProfileImage> imageOf(String typedCode, ImageKind kind) {
        return Codes.read(typedCode).flatMap(users::findByCode)
                .filter(u -> u.getStatus() == UserStatus.MEMBER)
                .flatMap(u -> images.findById(new ProfileImage.Key(u.getId(), kind)));
    }

    private static int versionOf(User me, ImageKind kind) {
        return kind == ImageKind.PICTURE ? me.getPictureVersion() : me.getBannerVersion();
    }

    private void setVersion(User me, ImageKind kind, int version) {
        if (kind == ImageKind.PICTURE) {
            me.pictureVersion(version);
            afterCommit(() -> {
                people.pictureChanged(me.getCode(), version);
                roomsShow(me);
            });
        } else {
            me.bannerVersion(version);
            // A new banner picture shows; without one, the kept colours do, or the generated banner.
            String shows = version > 0 ? "image" : me.getBannerColours() != null ? "colours" : null;
            me.bannerLook(me.getBannerColours(), shows);
        }
        users.save(me);
    }

    private void rename(User me, String name) {
        Instant now = clock.instant();
        List<NameChange> recent = nameChanges.findByUserIdAndChangedAtAfterOrderByChangedAtAsc(
                me.getId(), now.minus(NAME_WINDOW));
        if (recent.size() >= NAME_CHANGES) {
            Instant retryAt = recent.getFirst().getChangedAt().plus(NAME_WINDOW);
            long minutes = Math.max(1, Duration.between(now, retryAt).toSeconds() / 60 + 1);
            throw new NameLimitException(retryAt, "You've changed your name " + NAME_CHANGES
                    + " times in 30 minutes. You can change it again in " + minutes + " min.");
        }
        nameChanges.save(new NameChange(me.getId(), me.getName(), now));
        me.rename(name);
        afterCommit(() -> {
            people.renamed(me.getCode(), name);
            roomsShow(me);
        });
    }

    /**
     * Everyone who shows this person hears the change, once it's saved (workspace spec 0282): their name
     * and picture wherever the room shows them, and their profile as members and as admins read it.
     */
    private void told(User me) {
        events.publish(new XoveEvent.PersonChanged(me.getCode(), me.getName(),
                ImageAddress.of(me.getCode(), "picture", me.getPictureVersion())));
        events.publish(new XoveEvent.ProfileChanged(view(me, false), Audience.membersNotAdmins()));
        events.publish(new XoveEvent.ProfileChanged(view(me, true), Audience.admins()));
    }

    /** Where they are shows their new name and picture: today's room, and the one they're in of those people create. */
    private void roomsShow(User me) {
        room.changed();
        rooms.shownAnew(me.getCode());
    }

    /** The room learns a change only once it's saved: a save that fails leaves it as it was. */
    private static void afterCommit(Runnable tell) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            tell.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                tell.run();
            }
        });
    }

    private List<ProfileAccount> accountsOf(User me, List<AccountView> typed) {
        List<AccountView> list = typed == null ? List.of() : typed;
        if (list.size() > MAX_ACCOUNTS) {
            throw new NameRules.RuleBroken("Up to " + MAX_ACCOUNTS + " accounts.");
        }
        var networks = EnumSet.noneOf(Network.class);
        var kept = new ArrayList<ProfileAccount>();
        for (AccountView account : list) {
            if (account == null || account.network() == null) {
                throw new NameRules.RuleBroken("Say which network each account is on.");
            }
            if (!networks.add(account.network())) {
                throw new NameRules.RuleBroken("One account per network.");
            }
            kept.add(new ProfileAccount(me.getId(), account.network(), NameRules.handle(account.handle()),
                    NameRules.link(account.url()), kept.size()));
        }
        return kept;
    }

    private ProfileView view(User person, boolean forAdmin) {
        var previous = new LinkedHashSet<String>();
        nameChanges.findTop20ByUserIdOrderByChangedAtDesc(person.getId()).stream()
                .filter(change -> !change.isHidden() && !change.getName().equals(person.getName()))
                .map(NameChange::getName)
                .forEach(previous::add);
        List<String> hidden = forAdmin
                ? nameChanges.findByUserIdAndHiddenTrueOrderByChangedAtDesc(person.getId()).stream()
                        .map(NameChange::getName).distinct().toList()
                : null;
        return new ProfileView(person.getCode(), person.getName(),
                previous.stream().limit(PREVIOUS_NAMES).toList(), person.getAbout(),
                accounts.findByUserIdOrderByPositionAsc(person.getId()).stream().map(ProfileAccount::view).toList(),
                ImageAddress.of(person.getCode(), "picture", person.getPictureVersion()),
                ImageAddress.of(person.getCode(), "banner", person.getBannerVersion()),
                BannerColoursJson.read(person.getBannerColours()), person.getBannerShows(),
                person.isBannerPixels(),
                LocalDate.ofInstant(person.getCreatedAt(), ZoneOffset.UTC), userService.isAdmin(person) ? true : null,
                founders.isOne(person) ? true : null,
                hidden);
    }

    private MyProfileView withLimit(User me, ProfileView view) {
        Instant now = clock.instant();
        List<NameChange> recent = nameChanges.findByUserIdAndChangedAtAfterOrderByChangedAtAsc(
                me.getId(), now.minus(NAME_WINDOW));
        int left = Math.max(0, NAME_CHANGES - recent.size());
        Instant next = left > 0 ? null : recent.getFirst().getChangedAt().plus(NAME_WINDOW);
        return new MyProfileView(view, left, next);
    }
}
