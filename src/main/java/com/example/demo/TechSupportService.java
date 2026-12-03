package com.example.demo;

import com.example.demo.Models.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class TechSupportService {

    private static final Logger log = LoggerFactory.getLogger(TechSupportService.class);

    private final ITicketRepo repo;
    private final JavaMailSender mailSender;
    private final boolean mailEnabled;
    private final String fromEmail;
    private final Map<String, User> sessions = new ConcurrentHashMap<>();

    public TechSupportService(
            ITicketRepo repo,
            @Autowired(required = false) JavaMailSender mailSender,
            @Value("${app.mail.enabled:false}") boolean mailEnabled,
            @Value("${spring.mail.username:support@techsupport.com}") String fromEmail) {
        this.repo = repo;
        this.mailSender = mailSender;
        this.mailEnabled = mailEnabled;
        this.fromEmail = fromEmail;
    }

    // --- Auth ---
    public LoginRes login(LoginReq req) {
        if (req == null || req.username() == null || req.password() == null)
            throw new BusinessException("Username and password are required.");

        User user = repo.findUserByUsername(req.username().trim())
                .orElseThrow(() -> new BusinessException("Invalid credentials.", HttpStatus.UNAUTHORIZED));

        if (!Models.sha256Upper(req.password()).equalsIgnoreCase(user.getPasswordHash()))
            throw new BusinessException("Invalid credentials.", HttpStatus.UNAUTHORIZED);

        String token = UUID.randomUUID().toString();
        sessions.put(token, user);
        return new LoginRes(token, user.getId(), user.getFullName(), user.getEmail(), user.getUsername(),
                user.getRole(), user.canViewAllTickets(), user.canManageTickets(),
                user.canWriteInternalNotes(), user.canAssignAnyTechnician());
    }

    public User requireUser(String token) {
        if (token == null || !sessions.containsKey(token))
            throw new BusinessException("Missing or expired X-Auth-Token.", HttpStatus.UNAUTHORIZED);
        return sessions.get(token);
    }

    public void logout(String token) {
        if (token != null) sessions.remove(token);
    }

    // --- Tickets ---
    public List<TicketDetail> listTickets(User u, Integer staId, Integer priId, Integer empId,
                                          Integer cusId, String search, String sortBy, String sortDir) {
        if (u instanceof Customer) {
            cusId = u.getId();
        } else if (!u.canViewAllTickets()) {
            empId = u.getId();
        }
        return repo.findTickets(staId, priId, empId, cusId, search, sortBy, sortDir);
    }

    public TicketDetail getTicket(User u, int id) {
        TicketDetail t = repo.findTicketById(id)
                .orElseThrow(() -> new BusinessException("Ticket #" + id + " not found.", HttpStatus.NOT_FOUND));
        if (u instanceof Customer && t.cusId() != u.getId()) {
            throw new BusinessException("You can only view your own tickets.", HttpStatus.FORBIDDEN);
        }
        if (u instanceof Employee && !u.canViewAllTickets() && !Objects.equals(t.empId(), u.getId())) {
            throw new BusinessException("You can only view tickets assigned to you.", HttpStatus.FORBIDDEN);
        }
        return t;
    }

    @Transactional
    public TicketDetail createTicket(User u, CreateTicketReq req) {
        if (!(u instanceof Customer))
            throw new BusinessException("Only customers can create tickets.", HttpStatus.FORBIDDEN);
        if (req == null || req.title() == null || req.title().isBlank()
                || req.description() == null || req.description().isBlank()
                || req.catId() == null || req.priId() == null)
            throw new BusinessException("Title, description, category and priority are required.");

        int newId = repo.insertTicket(req.title().trim(), req.description().trim(),
                req.catId(), req.priId(), u.getId());
        repo.insertHistory(newId, null, 1, u.getId(), null, "Ticket created by the customer");

        String subject = "New ticket #" + newId + ": " + req.title().trim();
        String body = "Customer: " + u.getFullName() + " (" + u.getEmail() + "). " + req.description().trim();
        int notId = repo.insertNotification(newId, "NEW_TICKET", "support@techsupport.com", subject, body);
        scheduleMailAfterCommit(notId, "support@techsupport.com", subject, body);

        return repo.findTicketById(newId).orElseThrow();
    }

    @Transactional
    public TicketDetail assignTicket(User u, int id, AssignReq req) {
        if (!u.canManageTickets())
            throw new BusinessException("Only support staff can assign tickets.", HttpStatus.FORBIDDEN);

        TicketDetail t = getTicket(u, id);
        if (t.staId() == 6) throw new BusinessException("Closed tickets cannot be reassigned.");

        int targetEmpId = (req != null && req.empId() != null) ? req.empId() : u.getId();
        if (targetEmpId != u.getId() && !u.canAssignAnyTechnician())
            throw new BusinessException("Technicians can only self-assign; coordinators assign others.", HttpStatus.FORBIDDEN);

        String empEmail = repo.findEmployeeEmail(targetEmpId)
                .orElseThrow(() -> new BusinessException("Target employee not found.", HttpStatus.NOT_FOUND));

        repo.assignEmployee(id, targetEmpId);
        int nextSta = (t.staId() == 1) ? 2 : t.staId();
        String detail = (targetEmpId == u.getId())
                ? "Self-assigned by " + u.getFullName()
                : "Assigned by coordinator " + u.getFullName();
        repo.insertHistory(id, t.staId(), nextSta, null, u.getId(), detail);

        String subject = "You have been assigned ticket #" + id;
        String body = "Ticket: " + t.title();
        int notId = repo.insertNotification(id, "ASSIGNMENT", empEmail, subject, body);
        scheduleMailAfterCommit(notId, empEmail, subject, body);

        return repo.findTicketById(id).orElseThrow();
    }

    @Transactional
    public TicketDetail updateStatus(User u, int id, StatusReq req) {
        if (!u.canManageTickets())
            throw new BusinessException("Only support staff can change status.", HttpStatus.FORBIDDEN);
        if (req == null || req.newStatusId() == null)
            throw new BusinessException("newStatusId is required.");

        TicketDetail t = getTicket(u, id);
        int newSta = req.newStatusId();
        if (t.staId() == 6) throw new BusinessException("Ticket is already closed.");
        if (newSta < 2 || newSta > 6) throw new BusinessException("Invalid status (allowed 2..6).");
        if (t.empId() == null) throw new BusinessException("Assign a technician first.");
        if (newSta == 5 && (req.solution() == null || req.solution().isBlank()))
            throw new BusinessException("Solution is required to resolve a ticket.");
        if (newSta == 6 && t.staId() != 5)
            throw new BusinessException("Only RESOLVED tickets can be closed.");

        String cleanSol = req.solution() != null ? req.solution().trim() : null;
        repo.updateStatus(id, newSta, cleanSol);

        String detail = (req.detail() != null && !req.detail().isBlank()) ? req.detail().trim() : switch (newSta) {
            case 2 -> "Ticket assigned";
            case 3 -> "Work started";
            case 4 -> "Placed on hold";
            case 5 -> "Ticket marked as resolved";
            case 6 -> "Ticket permanently closed";
            default -> "Status updated";
        };
        repo.insertHistory(id, t.staId(), newSta, null, u.getId(), detail);

        if (newSta == 5) {
            String subject = "Your ticket #" + id + " has been resolved";
            String body = "Solution applied: " + cleanSol;
            int notId = repo.insertNotification(id, "RESOLVED", t.customerEmail(), subject, body);
            scheduleMailAfterCommit(notId, t.customerEmail(), subject, body);
        } else if (newSta == 6) {
            String subject = "Your ticket #" + id + " has been closed";
            String body = "The ticket \"" + t.title() + "\" has been permanently closed.";
            int notId = repo.insertNotification(id, "CLOSED", t.customerEmail(), subject, body);
            scheduleMailAfterCommit(notId, t.customerEmail(), subject, body);
        }
        return repo.findTicketById(id).orElseThrow();
    }

    @Transactional
    public List<CommentItem> addComment(User u, int id, CommentReq req) {
        if (req == null || req.text() == null || req.text().isBlank())
            throw new BusinessException("Comment text is required.");
        TicketDetail t = getTicket(u, id);
        if (t.staId() == 6) throw new BusinessException("Cannot comment on a closed ticket.");
        if (req.internal() && !u.canWriteInternalNotes())
            throw new BusinessException("Customers cannot post internal notes.", HttpStatus.FORBIDDEN);

        Integer cusId = (u instanceof Customer) ? u.getId() : null;
        Integer empId = (u instanceof Customer) ? null : u.getId();
        repo.insertComment(id, cusId, empId, req.text().trim(), req.internal());
        return repo.findComments(id, u.canWriteInternalNotes());
    }

    public List<CommentItem> getComments(User u, int id) {
        getTicket(u, id);
        return repo.findComments(id, u.canWriteInternalNotes());
    }

    public List<HistoryItem> getHistory(User u, int id) {
        getTicket(u, id);
        return repo.findHistory(id);
    }

    public Map<String, Object> getCatalogs() {
        return Map.of(
                "categories", repo.findCategories(),
                "priorities", repo.findPriorities(),
                "statuses", repo.findStatuses(),
                "workload", repo.findWorkload()
        );
    }

    public List<NotificationItem> getNotifications(User u) {
        if (!u.canViewAllTickets()) throw new BusinessException("Coordinator role required.", HttpStatus.FORBIDDEN);
        return repo.findRecentNotifications();
    }

    public int processPendingMails(User u) {
        if (!u.canViewAllTickets()) throw new BusinessException("Coordinator role required.", HttpStatus.FORBIDDEN);
        int sent = 0;
        for (NotificationItem n : repo.findPendingNotifications()) {
            if (sendMailNow(n.notId(), n.recipient(), n.subject(), n.body())) sent++;
        }
        return sent;
    }

    private void scheduleMailAfterCommit(int notId, String to, String subject, String body) {
        Runnable task = () -> CompletableFuture.runAsync(() -> sendMailNow(notId, to, subject, body));
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { task.run(); }
            });
        } else {
            task.run();
        }
    }

    private boolean sendMailNow(int notId, String to, String subject, String body) {
        try {
            if (mailEnabled && mailSender != null) {
                SimpleMailMessage msg = new SimpleMailMessage();
                msg.setFrom(fromEmail);
                msg.setTo(to);
                msg.setSubject(subject);
                msg.setText(body);
                mailSender.send(msg);
                log.info("[MAIL SENT] #{} -> {} | {}", notId, to, subject);
            } else {
                log.info("[MAIL SIMULATED] #{} -> {} | {}", notId, to, subject);
            }
            repo.markNotificationSent(notId);
            return true;
        } catch (Exception ex) {
            repo.markNotificationError(notId);
            log.error("[MAIL ERROR] #{} -> {}: {}", notId, to, ex.getMessage());
            return false;
        }
    }
}