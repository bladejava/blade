package desk;

import dev.bladejava.Blade;
import dev.bladejava.Paging;
import dev.bladejava.Problem;
import dev.bladejava.Upload;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DeskTest {
    private final Blade blade = Blade.run();
    private final String ann = blade.signIn("Ann");
    private final String bob = blade.signIn("Bob");
    private final String eve = blade.signIn("Eve");

    @AfterEach
    void close() {
        blade.close();
    }

    @Test
    void ownerCreatesProjectInvitesTeammateAndSharesFilesAndComments() throws Exception {
        var project = blade.as(ann).call(Desk::createProject, "Launch Q3");
        assertEquals("Launch Q3", project.name());
        assertEquals("OWNER", project.role());

        // Ann invites Bob by email; Bob accepts and sees the project
        var inviteId = blade.as(ann).call(Desk::inviteMember, project.id(), "bob@example.com");
        var joined = blade.as(bob).call(Desk::acceptInvite, inviteId);
        assertEquals("MEMBER", joined.role());
        assertEquals(List.of("Launch Q3"), blade.as(bob).call(Desk::projects).stream().map(Desk.Project::name).toList());

        // Invite link works only once
        assertThrows(Problem.class, () -> blade.as(eve).call(Desk::acceptInvite, inviteId));

        // Ann uploads a design file; Bob lists and downloads it via custom path and via signed URL
        byte[] specBytes = "Launch checklist v1".getBytes(StandardCharsets.UTF_8);
        var uploaded = blade.as(ann).call(Desk::addFile, project.id(), Upload.of("checklist.txt", "text/plain", specBytes));
        assertEquals("Ann", uploaded.author());
        assertEquals("checklist.txt", uploaded.file().name());

        var bobFiles = blade.as(bob).call(Desk::files, project.id(), Paging.page(1, 20));
        assertEquals(1, bobFiles.total());
        assertArrayEquals(specBytes, bobFiles.items().getFirst().file().bytes());

        // Custom path download over HTTP returns raw bytes with sandbox CSP + nosniff
        try (var http = HttpClient.newHttpClient()) {
            var req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + blade.port() + "/files/" + uploaded.id()))
                    .header("Authorization", "Bearer " + bob)
                    .GET().build();
            var res = http.send(req, BodyHandlers.ofByteArray());
            assertEquals(200, res.statusCode());
            assertArrayEquals(specBytes, res.body());
            assertEquals("nosniff", res.headers().firstValue("X-Content-Type-Options").orElse(""));
            assertEquals("sandbox", res.headers().firstValue("Content-Security-Policy").orElse(""));
            assertTrue(res.headers().firstValue("Content-Disposition").orElse("").startsWith("attachment;"));
        }

        // Bob posts a comment and Ann reads it
        blade.as(bob).call(Desk::addComment, project.id(), "Looks great, ready to ship!");
        blade.as(ann).call(Desk::addComment, project.id(), "Thanks!");
        var comments = blade.as(ann).call(Desk::comments, project.id(), Paging.page(1, 1));
        assertEquals("Bob", comments.items().getFirst().author());
        assertEquals("Looks great, ready to ship!", comments.items().getFirst().body());
        var more = blade.as(ann).call(Desk::comments, project.id(), Paging.after(comments.next().orElseThrow(), 1));
        assertEquals(List.of("Thanks!"), more.items().stream().map(Desk.Comment::body).toList());
        assertTrue(more.next().isEmpty());
    }

    @Test
    void outsiderCannotAccessInviteUploadOrCommentOnAnotherTeamsProject() {
        var project = blade.as(ann).call(Desk::createProject, "Secret Roadmap");
        blade.as(ann).call(Desk::addComment, project.id(), "Top secret");
        var att = blade.as(ann).call(Desk::addFile, project.id(),
                Upload.of("plan.txt", "text/plain", "secret".getBytes(StandardCharsets.UTF_8)));

        assertTrue(blade.as(eve).call(Desk::projects).isEmpty());
        assertThrows(Problem.class, () -> blade.as(eve).call(Desk::comments, project.id(), Paging.page(1, 20)));
        assertThrows(Problem.class, () -> blade.as(eve).call(Desk::files, project.id(), Paging.page(1, 20)));
        assertThrows(Problem.class, () -> blade.as(eve).call(Desk::downloadFile, att.id()));
        assertThrows(Problem.class, () -> blade.as(eve).call(Desk::addComment, project.id(), "Intruder"));
        assertThrows(Problem.class, () -> blade.as(eve).call(Desk::inviteMember, project.id(), "eve2@example.com"));
    }
}
