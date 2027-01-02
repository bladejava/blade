package dev.bladejava.test;

import dev.bladejava.Blade;
import dev.bladejava.Job;
import dev.bladejava.Json;
import dev.bladejava.Page;
import dev.bladejava.Paging;
import dev.bladejava.Read;
import dev.bladejava.Request;
import dev.bladejava.Response;
import dev.bladejava.internal.boot.Server;
import dev.bladejava.Slice;
import dev.bladejava.Upload;
import dev.bladejava.User;
import dev.bladejava.Write;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.ToolProvider;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static dev.bladejava.Who.ANY_USER;
import static dev.bladejava.Who.EVERYONE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClientCodeTest {

    public enum Status { ASKED, TO_PAY, PAID }

    public record BookingV1(
            long id,
            Instant startsAt,
            LocalDate day,
            BigDecimal price,
            UUID ref,
            Status status,
            Optional<String> payUrl,
            List<String> tags,
            Map<String, Integer> counts,
            Json extra
    ) {}

    public record BookingV2(
            long id,
            Instant beginsAt,
            LocalDate day,
            BigDecimal price,
            UUID ref,
            Status status,
            Optional<String> payUrl,
            List<String> tags,
            Map<String, Integer> counts,
            Json extra
    ) {}

    public record TreeNode(String label, Optional<TreeNode> child) {}
    public record Photo(Upload file) {}
    public record StudioAlbum(List<StudioAlbum> children, Map<String, Photo> photos) {}

    static class V1 {
        public static class Studio {
            @Write(ANY_USER)
            public StudioAlbum album(StudioAlbum album) {
                return album;
            }

            @Read(EVERYONE)
            public List<BookingV1> bookings() {
                return List.of();
            }

            @Read(EVERYONE)
            public Page<BookingV1> pages(Optional<String> room, Paging paging) {
                return null;
            }

            @Read(EVERYONE)
            public Slice<BookingV1> later(Paging paging) {
                return null;
            }

            @Read(EVERYONE)
            public TreeNode tree() {
                return new TreeNode("root", Optional.empty());
            }

            public record LoginResult(boolean successful) {}

            @Read(ANY_USER)
            public LoginResult lastLogin() {
                return new LoginResult(true);
            }

            @Write(ANY_USER)
            public Status book(Job job, User me, long slot, Optional<String> note) {
                return Status.ASKED;
            }

            @Write(value = ANY_USER, path = "PUT /v1/bookings/{id}")
            public BookingV1 renameBooking(long id, String label) {
                return null;
            }

            @Write(value = ANY_USER, path = "DELETE /v1/bookings/{id}")
            public void cancelBooking(long id) {}

            @Write(value = ANY_USER, path = "GET /v1/confirm/{token}")
            public String confirm(UUID token) {
                return token.toString();
            }

            @Read(value = EVERYONE, path = "/feed.xml")
            public Response feed() {
                return Response.of("application/xml", "<feed/>");
            }

            @Write(EVERYONE)
            public void webhook(Request request) {}
        }
    }

    static class V2 {
        public static class Studio {
            @Read(EVERYONE)
            public List<BookingV2> bookings() {
                return List.of();
            }

            @Read(EVERYONE)
            public Page<BookingV2> pages(Optional<String> room, Paging paging) {
                return null;
            }

            @Read(EVERYONE)
            public Slice<BookingV2> later(Paging paging) {
                return null;
            }

            @Read(EVERYONE)
            public TreeNode tree() {
                return new TreeNode("root", Optional.empty());
            }

            @Write(ANY_USER)
            public Status book(Job job, User me, long slot, Optional<String> note) {
                return Status.ASKED;
            }

            @Write(value = ANY_USER, path = "PUT /v1/bookings/{id}")
            public BookingV2 renameBooking(long id, String label) {
                return null;
            }

            @Write(value = ANY_USER, path = "DELETE /v1/bookings/{id}")
            public void cancelBooking(long id) {}

            @Write(value = ANY_USER, path = "GET /v1/confirm/{token}")
            public String confirm(UUID token) {
                return token.toString();
            }

            @Read(value = EVERYONE, path = "/feed.xml")
            public Response feed() {
                return Response.of("application/xml", "<feed/>");
            }

            @Write(EVERYONE)
            public void webhook(Request request) {}
        }
    }

    @Test
    void generatedBladeTsTypeChecksWithTscAndFailsWhenJavaRecordFieldChanges(@TempDir Path tempDir) throws Exception {
        var webRoot = locateTemplateWeb();
        var tsc = webRoot.resolve("node_modules/.bin/tsc").toAbsolutePath().normalize();

        var bladeTs = tempDir.resolve("blade.ts");
        Files.createFile(tempDir.resolve("blade.react.ts")); // there, so Blade writes it
        Server.client(bladeTs, new V1.Studio());

        var generatedV1 = Files.readString(bladeTs, StandardCharsets.UTF_8);
        assertTrue(generatedV1.contains("export type Status = \"ASKED\" | \"TO_PAY\" | \"PAID\";"), generatedV1);
        assertTrue(generatedV1.contains("startsAt: string"), generatedV1);
        assertTrue(generatedV1.contains("price: string"), generatedV1);
        assertTrue(generatedV1.contains("Status | JobRef"), generatedV1);
        assertTrue(!generatedV1.contains("webhook:"), "Webhooks should not be emitted in api");
        assertTrue(generatedV1.contains("export type StudioPagesInput = { readonly room?: string | null; readonly page?: number | null; readonly size?: number | null };"), generatedV1);
        assertTrue(generatedV1.contains("pages: action<StudioPagesInput, Page<BookingV1>>("), generatedV1);
        assertTrue(generatedV1.contains("later: action<StudioLaterInput, Slice<BookingV1>>("), generatedV1);
        assertTrue(generatedV1.contains("settings: call<SettingsView>(\"blade.settings\", \"read\", \"GET /api/blade/settings\")"), generatedV1);
        assertTrue(generatedV1.contains("saveSettings: action<BladeSaveSettingsInput, SettingGroup>(\"blade.saveSettings\", \"write\", \"POST /api/blade/settings/{name}\")"), generatedV1);
        assertTrue(generatedV1.contains("users: call<UsersView>(\"blade.users\", \"read\", \"GET /api/blade/admin/users\")"), generatedV1);
        assertTrue(generatedV1.contains("tables: call<TablesView>(\"blade.tables\", \"read\", \"GET /api/blade/admin/tables\")"), generatedV1);
        assertTrue(generatedV1.contains("errors: call<ErrorsView>(\"blade.errors\", \"read\", \"GET /api/blade/admin/errors\")"), generatedV1);

        // blade.ts alone: no package at all, and Node can run it as it is (erasableSyntaxOnly).
        Files.writeString(tempDir.resolve("plain.ts"), """
                import { api, auth, createClient, files, isJobRef, type BookingV1, type LoginResult, type Page, type Slice, type StudioAlbumInput } from "./blade";

                export async function run(): Promise<string> {
                  const other = createClient({ baseUrl: "https://example.com", token: () => null });
                  const sent: { sent: boolean } = await auth.requestEmailCode({ email: "a@b.c", name: "A" });
                  const signed: LoginResult = await auth.verifyEmailCode({ email: "a@b.c", code: "123456" });
                  const presigned = await files.presign({ name: "clip.mp4", type: "video/mp4", size: 42 });
                  void [sent.sent, signed.token, presigned.id, presigned.uploadUrl, presigned.method, presigned.headers["Content-Length"], presigned.url];
                  const bookings: BookingV1[] = await other.api.studio.bookings();
                  const input: StudioAlbumInput = { album: {
                    photos: { cover: { file: new File([], "cover.png") } },
                    children: [{ photos: { icon: { file: presigned.id } }, children: [] }],
                  } };
                  const album = await api.studio.album(input);
                  const cover: string = album.photos["cover"]!.file.url;
                  // @ts-expect-error Returned file metadata is not a File or an upload id.
                  await api.studio.album({ album });
                  void cover;
                  const out = await api.studio.book({ slot: 1, note: "window" }, { idempotencyKey: "k" });
                  if (isJobRef(out)) other.jobs.watch(out.job, (progress) => progress.shown)();
                  await api.studio.cancelBooking({ id: 1 });
                  const page: Page<BookingV1> = await api.studio.pages({ page: 2, size: 10 });
                  const later: Slice<BookingV1> = await api.studio.later({ after: page.items.length > 0 ? "cursor" : null });
                  const successful: boolean = (await api.studio.lastLogin()).successful;
                  void [page.total, later.next, successful];
                  const raw = await api.studio.feed();
                  void raw.status;
                  return bookings.map((b) => `${b.startsAt} ${b.price} ${b.counts["a"]}`).join();
                }
                """, StandardCharsets.UTF_8);
        Files.writeString(tempDir.resolve("plain.json"), tsconfig("\"include\": [\"plain.ts\"]", ""));
        var plain = runTsc(tsc, tempDir, "plain.json");
        assertEquals(0, plain.exitCode(), "blade.ts without any package:\n" + plain.output());

        Files.writeString(tempDir.resolve("app.tsx"), """
                import { useMutation, useQuery } from "@tanstack/react-query";
                import { api, auth } from "./blade";
                import { mutation, query, useJob, usePages } from "./blade.react";

                export function BookingsPage() {
                  const bookings = useQuery(query(api.studio.bookings));
                  const me = useQuery(query(auth.me));
                  const book = useMutation(mutation(api.studio.book));
                  const rename = useMutation(mutation(api.studio.renameBooking));
                  const out = useMutation(mutation(auth.logout));
                  const job = useJob<string>(null);
                  const pages = usePages(api.studio.pages, { room: "a" });
                  const later = usePages(api.studio.later, {});

                  return (
                    <div>
                      <span>{me.data?.user?.name}</span>
                      <span>{job.shown}</span>
                      {pages.items.map((b) => <span key={b.id}>{b.startsAt}</span>)}
                      {later.hasNextPage && <button type="button" onClick={() => void later.fetchNextPage()}>{later.items.length}</button>}
                      {bookings.data?.map((b) => (
                        <button type="button" key={b.id} onClick={() => { book.mutate({ slot: b.id }); rename.mutate({ id: b.id, label: "x" }); out.mutate(); }}>
                          {b.startsAt} - {b.status} - {b.tags.join(",")}
                        </button>
                      ))}
                    </div>
                  );
                }
                """, StandardCharsets.UTF_8);

        var modules = webRoot.resolve("node_modules").toAbsolutePath().normalize().toString().replace("\\", "/");
        Files.writeString(tempDir.resolve("tsconfig.json"), tsconfig("\"include\": [\"app.tsx\"]", """
                "jsx": "react-jsx",
                "paths": {
                  "react": ["%1$s/@types/react/index.d.ts"],
                  "react/jsx-runtime": ["%1$s/@types/react/jsx-runtime.d.ts"],
                  "@tanstack/react-query": ["%1$s/@tanstack/react-query"]
                },
                """.formatted(modules)));

        var pass = runTsc(tsc, tempDir, "tsconfig.json");
        assertEquals(0, pass.exitCode(), "Expected tsc to pass on matching blade.ts, got:\n" + pass.output());

        // Rename Java record field startsAt -> beginsAt and regenerate blade.ts
        Server.client(bladeTs, new V2.Studio());
        var fail = runTsc(tsc, tempDir, "tsconfig.json");
        assertNotEquals(0, fail.exitCode(), "Expected tsc to fail after renaming startsAt -> beginsAt");
        assertTrue(fail.output().contains("startsAt"), "Expected tsc error to mention missing 'startsAt', got:\n" + fail.output());
        System.out.println("TSC_PASS_EXIT=" + pass.exitCode());
        System.out.println("TSC_FAIL_EXIT=" + fail.exitCode());
        System.out.println("TSC_FAIL_OUTPUT:\n" + fail.output());
    }

    @Test
    void bladeMainWithClientFlagGeneratesBladeTsWithoutStartingServerOrDatabase(@TempDir Path tempDir) throws Exception {
        var classes = tempDir.resolve("classes");
        Files.createDirectories(classes);
        var src = tempDir.resolve("SampleApp.java");
        Files.writeString(src, """
                import dev.bladejava.Read;
                import dev.bladejava.Write;
                import static dev.bladejava.Who.EVERYONE;
                public class SampleApp {
                    public record Note(long id, String text) {}
                    @Read(EVERYONE)
                    public Note latest() { return new Note(1, "hi"); }
                    @Write(EVERYONE)
                    public Note saveNote(String text) { return new Note(2, text); }
                }
                """, StandardCharsets.UTF_8);

        var compiler = ToolProvider.getSystemJavaCompiler();
        var rc = compiler.run(null, null, null,
                "-parameters",
                "-cp", System.getProperty("java.class.path"),
                "-d", classes.toString(),
                src.toString());
        assertEquals(0, rc);

        var outBladeTs = tempDir.resolve("web/src/blade.ts");
        var javaBin = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        var pb = new ProcessBuilder(
                javaBin,
                "-cp", classes + System.getProperty("path.separator") + System.getProperty("java.class.path"),
                Blade.class.getName(),
                "--client",
                outBladeTs.toString());
        pb.environment().remove("DATABASE_URL");
        pb.redirectErrorStream(true);
        var process = pb.start();
        var output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(0, process.waitFor(), "Blade --client failed: " + output);
        var generated = Files.readString(outBladeTs, StandardCharsets.UTF_8);
        assertTrue(generated.contains("export type Note = { readonly id: number; readonly text: string };"), generated);
        assertTrue(generated.contains("latest: call<Note>(\"sampleApp.latest\", \"read\", \"GET /api/sampleApp/latest\")"), generated);
        assertTrue(generated.contains("saveNote: action<SampleAppSaveNoteInput, Note>(\"sampleApp.saveNote\", \"write\", \"POST /api/sampleApp/saveNote\")"), generated);
    }

    private record TscResult(int exitCode, String output) {}

    private static String tsconfig(String include, String more) {
        return """
                {
                  "compilerOptions": {
                    "target": "ES2023",
                    "lib": ["ES2023", "DOM", "DOM.Iterable"],
                    "types": [],
                    "module": "ESNext",
                    "moduleResolution": "Bundler",
                    "strict": true,
                    "noUncheckedIndexedAccess": true,
                    "noUnusedLocals": true,
                    "noUnusedParameters": true,
                    "noFallthroughCasesInSwitch": true,
                    "isolatedModules": true,
                    "erasableSyntaxOnly": true,
                    "noEmit": true,
                    %s
                    "skipLibCheck": true
                  },
                  %s
                }
                """.formatted(more, include);
    }

    private static TscResult runTsc(Path tsc, Path workDir, String config) throws IOException, InterruptedException {
        var pb = new ProcessBuilder(tsc.toString(), "--noEmit", "-p", workDir.resolve(config).toString());
        pb.directory(workDir.toFile());
        pb.redirectErrorStream(true);
        var process = pb.start();
        var output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        return new TscResult(process.waitFor(), output);
    }

    private static Path locateTemplateWeb() {
        for (var candidate : List.of(Path.of("template/web"), Path.of("../template/web"))) {
            if (Files.isRegularFile(candidate.resolve("node_modules/.bin/tsc"))) return candidate;
        }
        throw new IllegalStateException("Could not locate template/web/node_modules/.bin/tsc from " + Path.of("").toAbsolutePath());
    }
}
