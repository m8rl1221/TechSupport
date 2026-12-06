package com.example.demo;

import org.springframework.http.HttpStatus;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;

public final class Models {

    private Models() {}

    // --- POO: Clase Abstracta + Encapsulamiento ---
    public abstract static class User {
        private final int id;
        private final String firstName, lastName, email, username, passwordHash;
        private final boolean active;

        protected User(int id, String firstName, String lastName, String email,
                       String username, String passwordHash, boolean active) {
            this.id = id;
            this.firstName = firstName;
            this.lastName = lastName;
            this.email = email;
            this.username = username;
            this.passwordHash = passwordHash;
            this.active = active;
        }

        public int getId() { return id; }
        public String getFullName() { return firstName + " " + lastName; }
        public String getEmail() { return email; }
        public String getUsername() { return username; }
        public String getPasswordHash() { return passwordHash; }
        public boolean isActive() { return active; }

        public abstract String getRole();
        public abstract boolean canViewAllTickets();
        public abstract boolean canManageTickets();
        public abstract boolean canWriteInternalNotes();
        public abstract boolean canAssignAnyTechnician();
    }

    // --- Herencia y Polimorfismo (@Override) ---
    public static class Customer extends User {
        private final String phone, department;

        public Customer(int id, String firstName, String lastName, String email,
                        String username, String passwordHash, boolean active,
                        String phone, String department) {
            super(id, firstName, lastName, email, username, passwordHash, active);
            this.phone = phone;
            this.department = department;
        }

        public String getPhone() { return phone; }
        public String getDepartment() { return department; }

        @Override public String getRole() { return "CUSTOMER"; }
        @Override public boolean canViewAllTickets() { return false; }
        @Override public boolean canManageTickets() { return false; }
        @Override public boolean canWriteInternalNotes() { return false; }
        @Override public boolean canAssignAnyTechnician() { return false; }
    }

    public static class Employee extends User {
        private final String empRole;

        public Employee(int id, String firstName, String lastName, String email,
                        String username, String passwordHash, boolean active, String empRole) {
            super(id, firstName, lastName, email, username, passwordHash, active);
            this.empRole = empRole;
        }

        @Override public String getRole() { return empRole; }
        @Override public boolean canViewAllTickets() {
            return "COORDINATOR".equalsIgnoreCase(empRole);
        }
        @Override public boolean canManageTickets() { return true; }
        @Override public boolean canWriteInternalNotes() { return true; }
        @Override public boolean canAssignAnyTechnician() {
            return "COORDINATOR".equalsIgnoreCase(empRole);
        }
    }

    // --- Excepción personalizada ---
    public static class BusinessException extends RuntimeException {
        private final HttpStatus status;

        public BusinessException(String message) {
            this(message, HttpStatus.BAD_REQUEST);
        }

        public BusinessException(String message, HttpStatus status) {
            super(message);
            this.status = status;
        }

        public HttpStatus getStatus() { return status; }
    }

    // --- Hash SHA-256 en mayúsculas (compatible con SQL Server HASHBYTES) ---
    public static String sha256Upper(String text) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(64);
            for (byte b : hash) sb.append(String.format("%02X", b));
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 error", e);
        }
    }

    // --- Requests ---
    public record LoginReq(String username, String password) {}
    public record CreateTicketReq(String title, String description, Integer catId, Integer priId) {}
    public record AssignReq(Integer empId) {}
    public record StatusReq(Integer newStatusId, String solution, String detail) {}
    public record CommentReq(String text, boolean internal) {}

    // --- Responses / DTOs ---
    public record LoginRes(
            String token, int id, String fullName, String email, String username, String role,
            boolean canViewAllTickets, boolean canManageTickets,
            boolean canWriteInternalNotes, boolean canAssignAnyTechnician
    ) {}

    public record TicketDetail(
            int ticId, String title, String description, String category,
            int priId, String priority, int staId, String status,
            int cusId, String customer, String customerEmail,
            Integer empId, String technician,
            LocalDateTime createdAt, LocalDateTime assignedAt,
            LocalDateTime resolvedAt, LocalDateTime closedAt,
            String solution, Integer hoursElapsed
    ) {}

    public record CommentItem(
            int comId, int ticId, String authorName, String authorType,
            LocalDateTime date, String text, boolean internal
    ) {}

    public record HistoryItem(
            int hisId, int ticId, LocalDateTime date,
            String previousStatus, String newStatus, String authorName, String detail
    ) {}

    public record WorkloadItem(int empId, String employee, String empRole, int activeTickets) {}
    public record CategoryItem(int catId, String catName, String catDescription) {}
    public record PriorityItem(int priId, String priName, int responseHours) {}
    public record StatusItem(int staId, String staName) {}
    public record NotificationItem(
            int notId, int ticId, String type, String recipient, String subject,
            String body, LocalDateTime date, String status, LocalDateTime sentAt, int attempts
    ) {}
}