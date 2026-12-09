package desk;

import dev.bladejava.Db;
import dev.bladejava.Mail;
import dev.bladejava.Page;
import dev.bladejava.Paging;
import dev.bladejava.Problem;
import dev.bladejava.Read;
import dev.bladejava.Slice;
import dev.bladejava.Upload;
import dev.bladejava.User;
import dev.bladejava.Write;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** A small SaaS where teams share projects, files, comments, and email invites. */
class Desk {
    record Project(long id, String name, String role) {}
    record Attachment(long id, String author, Upload file, Instant createdAt) {}
    record Comment(long id, String author, String body, Instant createdAt) {}

    @Write(about = "Create a new shared project.")
    Project createProject(User me, String name) {
        var clean = name.strip();
        if (clean.isEmpty()) throw new Problem("Project name is required.");
        long id = Db.one(Long.class, "insert into project(name, owner) values(?, ?) returning id", clean, me.id());
        Db.run("insert into member(project, person, role) values(?, ?, 'OWNER')", id, me.id());
        return new Project(id, clean, "OWNER");
    }

    @Read(about = "List projects you belong to.")
    List<Project> projects(User me) {
        return Db.list(Project.class, """
                select p.id, p.name, m.role
                from project p join member m on m.project = p.id
                where m.person = ? order by p.id""", me.id());
    }

    @Write(about = "Invite a teammate to a project by email.")
    UUID inviteMember(User me, long projectId, String email) {
        var project = requireMember(me, projectId);
        var cleanEmail = email.strip();
        if (!cleanEmail.contains("@")) throw new Problem("Enter a valid email address.");
        var inviteId = UUID.randomUUID();
        Db.run("insert into invite(id, project, email, invited_by) values(?, ?, ?, ?)",
                inviteId, projectId, cleanEmail, me.id());
        Mail.send(cleanEmail, "You are invited to " + project.name(),
                "You have been invited by **%s** to collaborate on **%s**.\n\n[Join %s](%s)",
                me.name(), project.name(), project.name(), "https://desk.example/invite/" + inviteId);
        return inviteId;
    }

    @Write(about = "Accept a project invitation link.")
    Project acceptInvite(User me, UUID inviteId) {
        var projectId = Db.list(Long.class, """
                update invite set accepted_at = now()
                where id = ? and accepted_at is null returning project""", inviteId)
                .stream().findFirst()
                .orElseThrow(() -> new Problem("This invite link is invalid or already used."));
        Db.run("insert into member(project, person, role) values(?, ?, 'MEMBER') on conflict do nothing",
                projectId, me.id());
        return requireMember(me, projectId);
    }

    @Write(about = "Upload a file to a shared project.")
    Attachment addFile(User me, long projectId, Upload file) {
        requireMember(me, projectId);
        return Db.one(Attachment.class, """
                with a as (insert into attachment(project, author, file) values(?, ?, ?) returning *)
                select a.id, u.name as author, a.file, a.created_at
                from a join users u on u.id = a.author""", projectId, me.id(), file);
    }

    @Read(about = "List files shared in a project, a page at a time.")
    Page<Attachment> files(User me, long projectId, Paging paging) {
        requireMember(me, projectId);
        return Db.page(Attachment.class, paging, """
                select a.id, u.name as author, a.file, a.created_at
                from attachment a join users u on u.id = a.author
                where a.project = ? order by a.id""", projectId);
    }

    @Read(path = "/files/{attachmentId}", about = "Download a project attachment directly.")
    Upload downloadFile(User me, long attachmentId) {
        return Db.list(Upload.class, """
                select a.file from attachment a
                join member m on m.project = a.project
                where a.id = ? and m.person = ?""", attachmentId, me.id())
                .stream().findFirst()
                .orElseThrow(() -> new Problem("File not found."));
    }

    @Write(about = "Post a comment on a shared project.")
    Comment addComment(User me, long projectId, String body) {
        requireMember(me, projectId);
        var clean = body.strip();
        if (clean.isEmpty()) throw new Problem("Comment cannot be empty.");
        return Db.one(Comment.class, """
                with c as (insert into comment(project, author, body) values(?, ?, ?) returning *)
                select c.id, u.name as author, c.body, c.created_at
                from c join users u on u.id = c.author""", projectId, me.id(), clean);
    }

    @Read(about = "Read comments on a shared project, and more after the last one read.")
    Slice<Comment> comments(User me, long projectId, Paging paging) {
        requireMember(me, projectId);
        return Db.after(Comment.class, paging, """
                select c.id, u.name as author, c.body, c.created_at
                from comment c join users u on u.id = c.author
                where c.project = ? order by c.id""", projectId);
    }

    private Project requireMember(User me, long projectId) {
        return Db.list(Project.class, """
                select p.id, p.name, m.role
                from project p join member m on m.project = p.id
                where p.id = ? and m.person = ?""", projectId, me.id())
                .stream().findFirst()
                .orElseThrow(() -> new Problem("Project not found."));
    }
}
