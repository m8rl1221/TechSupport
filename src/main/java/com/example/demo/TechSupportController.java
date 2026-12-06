package com.example.demo;

import com.example.demo.Models.*;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
@CrossOrigin(origins = "*")
public class TechSupportController {

    private final TechSupportService service;

    public TechSupportController(TechSupportService service) {
        this.service = service;
    }

    // --- Auth ---
    @PostMapping("/auth/login")
    public LoginRes login(@RequestBody LoginReq req) {
        return service.login(req);
    }

    @PostMapping("/auth/logout")
    public Map<String, String> logout(@RequestHeader(value = "X-Auth-Token", required = false) String token) {
        service.logout(token);
        return Map.of("message", "Logged out");
    }

    // --- Tickets ---
    @GetMapping("/tickets")
    public List<TicketDetail> listTickets(
            @RequestHeader("X-Auth-Token") String token,
            @RequestParam(name = "staId", required = false) Integer staId,
            @RequestParam(name = "priId", required = false) Integer priId,
            @RequestParam(name = "empId", required = false) Integer empId,
            @RequestParam(name = "cusId", required = false) Integer cusId,
            @RequestParam(name = "search", required = false) String search,
            @RequestParam(name = "sortBy", defaultValue = "priority") String sortBy,
            @RequestParam(name = "sortDir", defaultValue = "ASC") String sortDir) {
        return service.listTickets(service.requireUser(token), staId, priId, empId, cusId, search, sortBy, sortDir);
    }

    @GetMapping("/tickets/{id}")
    public TicketDetail getTicket(@RequestHeader("X-Auth-Token") String token, @PathVariable("id") int id) {
        return service.getTicket(service.requireUser(token), id);
    }

    @PostMapping("/tickets")
    @ResponseStatus(HttpStatus.CREATED)
    public TicketDetail createTicket(@RequestHeader("X-Auth-Token") String token, @RequestBody CreateTicketReq req) {
        return service.createTicket(service.requireUser(token), req);
    }

    @PatchMapping("/tickets/{id}/assign")
    public TicketDetail assignTicket(@RequestHeader("X-Auth-Token") String token,
                                     @PathVariable("id") int id,
                                     @RequestBody(required = false) AssignReq req) {
        return service.assignTicket(service.requireUser(token), id, req);
    }

    @PatchMapping("/tickets/{id}/status")
    public TicketDetail updateStatus(@RequestHeader("X-Auth-Token") String token,
                                     @PathVariable("id") int id,
                                     @RequestBody StatusReq req) {
        return service.updateStatus(service.requireUser(token), id, req);
    }

    @GetMapping("/tickets/{id}/comments")
    public List<CommentItem> getComments(@RequestHeader("X-Auth-Token") String token, @PathVariable("id") int id) {
        return service.getComments(service.requireUser(token), id);
    }

    @PostMapping("/tickets/{id}/comments")
    @ResponseStatus(HttpStatus.CREATED)
    public List<CommentItem> addComment(@RequestHeader("X-Auth-Token") String token,
                                        @PathVariable("id") int id, @RequestBody CommentReq req) {
        return service.addComment(service.requireUser(token), id, req);
    }

    @GetMapping("/tickets/{id}/history")
    public List<HistoryItem> getHistory(@RequestHeader("X-Auth-Token") String token, @PathVariable("id") int id) {
        return service.getHistory(service.requireUser(token), id);
    }

    // --- Catálogos, Carga de Técnicos y Notificaciones ---
    @GetMapping("/catalogs")
    public Map<String, Object> catalogs(@RequestHeader("X-Auth-Token") String token) {
        service.requireUser(token);
        return service.getCatalogs();
    }

    @GetMapping("/notifications")
    public List<NotificationItem> notifications(@RequestHeader("X-Auth-Token") String token) {
        return service.getNotifications(service.requireUser(token));
    }

    @PostMapping("/notifications/process")
    public Map<String, Integer> processMails(@RequestHeader("X-Auth-Token") String token) {
        return Map.of("processed", service.processPendingMails(service.requireUser(token)));
    }

    // --- Manejo de Excepciones ---
    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<Object> onBusiness(BusinessException ex) {
        return errorBody(ex.getStatus(), ex.getMessage());
    }

    @ExceptionHandler(DataAccessException.class)
    public ResponseEntity<Object> onDb(DataAccessException ex) {
        return errorBody(HttpStatus.INTERNAL_SERVER_ERROR, "Database error: " + ex.getMostSpecificCause().getMessage());
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Object> onAny(Exception ex) {
        return errorBody(HttpStatus.INTERNAL_SERVER_ERROR, ex.getClass().getSimpleName() + ": " + ex.getMessage());
    }

    private ResponseEntity<Object> errorBody(HttpStatus status, String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("timestamp", LocalDateTime.now());
        body.put("status", status.value());
        body.put("error", message);
        return ResponseEntity.status(status).body(body);
    }
}