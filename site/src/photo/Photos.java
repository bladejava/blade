package photo;

import dev.bladejava.Db;
import dev.bladejava.Job;
import dev.bladejava.Problem;
import dev.bladejava.Read;
import dev.bladejava.Request;
import dev.bladejava.Settings;
import dev.bladejava.Upload;
import dev.bladejava.User;
import dev.bladejava.Write;
import java.util.List;
import java.util.Optional;

import static dev.bladejava.Who.EVERYONE;
import static dev.bladejava.Who.GUEST;

/** Removes the background of photos. The first ones are free, then people pay. */
class Photos {
    record Shop(int freePhotos, int packPhotos, int packCents) implements Settings {
        Shop() { this(3, 20, 500); } // what it starts with
    }

    record Photo(long id, Upload original, Optional<Upload> cutout) {}
    record Account(int left, int packPhotos, int packCents, boolean canBuy, List<Photo> photos) {}

    final Model model;
    final Stripe stripe;

    Photos() {
        this(new Model(), new Stripe());
    }

    /** For tests. */
    Photos(Model model, Stripe stripe) {
        this.model = model;
        this.stripe = stripe;
    }

    @Write(value = GUEST, limit = "20/day, 300/day for all")
    Photo removeBackground(Job job, User me, Upload photo) {
        var id = job.save(this::charge, me.id(), photo);
        var cutout = job.retry(model::removeBackground, photo);
        return job.save(this::keep, id, cutout);
    }

    @Read(GUEST) Account account(User me) {
        var shop = Settings.get(Shop.class);
        return new Account(left(me.id()), shop.packPhotos(), shop.packCents(), stripe.isConnected(), Db.list(Photo.class,
                "select id, original, cutout from photo where person = ? order by id desc limit 8", me.id()));
    }

    @Write(limit = "20/day", about = "The address of the Stripe page where this user buys more photos.")
    String buy(Job job, User me) {
        return job.retry(stripe::checkout, me.id(), job.key());
    }

    @Write(EVERYONE) void paid(Request request) {
        stripe.payment(request).ifPresent(payment -> // Stripe may tell us more than once
                Db.run("insert into credit(person, amount, payment) values(?, ?, ?) on conflict do nothing",
                        payment.person(), payment.photos(), payment.id()));
    }

    /** Takes one photo off the account. A file that is no photo is refused here, before it costs anything. */
    long charge(long person, Upload photo) {
        if (left(person) < 1) throw new Problem("No photos left.");
        if (!Picture.isReadable(photo.bytes())) throw new Problem("This is not a JPEG or PNG of up to 16 megapixels.");
        var id = Db.one(Long.class, "insert into photo(person, original) values(?, ?) returning id", person, photo);
        Db.run("insert into credit(person, amount, photo) values(?, -1, ?)", person, id);
        return id;
    }

    Photo keep(long id, Upload cutout) {
        return Db.one(Photo.class, """
                update photo set cutout = ? where id = ?
                returning id, original, cutout""", cutout, id);
    }

    private int left(long person) {
        return Settings.get(Shop.class).freePhotos()
                + Db.one(Integer.class, "select coalesce(sum(amount), 0)::int from credit where person = ?", person);
    }
}
