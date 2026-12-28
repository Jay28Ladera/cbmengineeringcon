package com.asmsi.admin_system.service;

import com.asmsi.admin_system.accounting.EmployeeJob;
import com.asmsi.admin_system.accounting.EmployeeJobRepository;
import com.asmsi.admin_system.entity.Employee;
import com.asmsi.admin_system.entity.JobOrder;
import com.asmsi.admin_system.inventory.Lookups;
import com.asmsi.admin_system.repository.EmployeeRepository;
import com.asmsi.admin_system.repository.JobOrderRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;

/**
 * The crew of a job order: the employees working on it. An employee is on one job order at a time; putting them on
 * another moves them. The same record tells payroll which job order their pay is charged to (Accounting › Payroll).
 */
@Service
public class JobCrewService {

    private final EmployeeJobRepository links;
    private final EmployeeRepository employees;
    private final JobOrderRepository jobOrders;
    private final Lookups lookups;

    public JobCrewService(EmployeeJobRepository links, EmployeeRepository employees, JobOrderRepository jobOrders, Lookups lookups) {
        this.links = links; this.employees = employees; this.jobOrders = jobOrders; this.lookups = lookups;
    }

    @org.springframework.beans.factory.annotation.Autowired private com.asmsi.admin_system.repository.JobStaffRepository office;

    /** One person on the crew; assignedBy is empty when only payroll put them on this job order. Office staff can be on many. */
    public record Member(Employee employee, LocalDateTime assignedAt, String assignedBy, boolean office) {}

    /** Someone who can be added, with the job order they are on now (if any). */
    public record Candidate(Employee employee, Long jobId, String jobLabel) {}

    public record Result(int added, List<String> moved) {}

    static boolean closed(JobOrder j) { return "COMPLETED".equals(j.getStatus()) || "CANCELLED".equals(j.getStatus()); }

    @Transactional(readOnly = true)
    public List<Member> crew(Long jobId) {
        Map<Long, EmployeeJob> byEmployee = new HashMap<>();
        for (EmployeeJob l : links.findByJobOrderId(jobId)) byEmployee.put(l.employeeId, l);
        List<Member> out = new ArrayList<>();
        for (Employee e : employees.findAllById(byEmployee.keySet())) {
            EmployeeJob l = byEmployee.get(e.getId());
            out.add(new Member(e, l.assignedAt, l.assignedBy, false));
        }
        Map<Long, com.asmsi.admin_system.entity.JobStaff> staff = new HashMap<>();
        for (var s : office.findByJobOrderId(jobId)) if (!byEmployee.containsKey(s.employeeId)) staff.put(s.employeeId, s);
        for (Employee e : employees.findAllById(staff.keySet())) out.add(new Member(e, staff.get(e.getId()).assignedAt, staff.get(e.getId()).assignedBy, true));
        out.sort(Comparator.comparing((Member m) -> m.employee().getFullName() == null ? "" : m.employee().getFullName(), String.CASE_INSENSITIVE_ORDER));
        return out;
    }

    /** Active employees not on this crew yet, by name. */
    @Transactional(readOnly = true)
    public List<Candidate> candidates(Long jobId) {
        Map<Long, Long> jobOf = new HashMap<>();
        for (EmployeeJob l : links.findAll()) if (l.jobOrderId != null) jobOf.put(l.employeeId, l.jobOrderId);
        Map<Long, Lookups.JobRef> jobs = lookups.jobMap();
        Set<Long> here = new HashSet<>();
        for (var s : office.findByJobOrderId(jobId)) here.add(s.employeeId);
        List<Candidate> out = new ArrayList<>();
        for (Employee e : employees.findByActiveTrue()) {
            Long now = jobOf.get(e.getId());
            if (jobId.equals(now) || here.contains(e.getId())) continue;
            Lookups.JobRef j = now == null || e.isOffice() ? null : jobs.get(now);
            out.add(new Candidate(e, now, j == null ? null : j.number()));
        }
        out.sort(Comparator.comparing((Candidate c) -> c.employee().getFullName() == null ? "" : c.employee().getFullName(), String.CASE_INSENSITIVE_ORDER));
        return out;
    }

    /** Puts these employees on the crew, moving anyone who is on another job order. */
    @Transactional
    public Result add(Long jobId, Collection<Long> employeeIds, String by) {
        JobOrder job = jobOrders.findById(jobId).orElseThrow(() -> new IllegalArgumentException("That job order no longer exists."));
        if (closed(job)) throw new IllegalStateException("This job order is " + job.getStatus().toLowerCase(Locale.ROOT) + ", so no one can be added to its crew.");
        if (employeeIds == null || employeeIds.isEmpty()) throw new IllegalArgumentException("Tick the employees to add.");
        Map<Long, EmployeeJob> current = new HashMap<>();
        links.findAllById(employeeIds).forEach(l -> current.put(l.employeeId, l));
        Map<Long, Lookups.JobRef> jobs = lookups.jobMap();
        LocalDateTime now = LocalDateTime.now();
        int added = 0;
        List<String> moved = new ArrayList<>();
        for (Employee e : employees.findAllById(employeeIds)) {
            if (!e.isActive()) continue;
            if (e.isOffice()) {
                if (office.findByJobOrderIdAndEmployeeId(jobId, e.getId()).isPresent()) continue;
                var s = new com.asmsi.admin_system.entity.JobStaff();
                s.jobOrderId = jobId; s.employeeId = e.getId(); s.assignedBy = by;
                office.save(s);
                added++;
                continue;
            }
            EmployeeJob l = current.getOrDefault(e.getId(), new EmployeeJob(e.getId(), null));
            if (jobId.equals(l.jobOrderId) && l.assignedAt != null) continue;
            if (l.jobOrderId != null && !jobId.equals(l.jobOrderId)) {
                Lookups.JobRef from = jobs.get(l.jobOrderId);
                moved.add(e.getFullName() + (from != null ? " (from " + from.number() + ")" : ""));
            }
            l.jobOrderId = jobId; l.assignedAt = now; l.assignedBy = by;
            links.save(l);
            added++;
        }
        if (added == 0) throw new IllegalArgumentException("They are already on this crew.");
        return new Result(added, moved);
    }

    /** Moves someone on this crew to another job order's crew. Returns a sentence for the page. */
    @Transactional
    public String transfer(Long fromJob, Long employeeId, Long toJob, String by) {
        EmployeeJob l = employeeId == null ? null : links.findById(employeeId).filter(x -> fromJob.equals(x.jobOrderId)).orElse(null);
        if (l == null) throw new IllegalArgumentException("That person is not on this crew.");
        if (toJob == null) throw new IllegalArgumentException("Choose the job order to move them to.");
        if (toJob.equals(fromJob)) throw new IllegalArgumentException("They are already on this job order.");
        JobOrder to = jobOrders.findById(toJob).orElseThrow(() -> new IllegalArgumentException("That job order no longer exists."));
        if (closed(to)) throw new IllegalStateException(to.getJobOrderNumber() + " is " + to.getStatus().toLowerCase(Locale.ROOT) + ", so no one can be moved there.");
        l.jobOrderId = toJob; l.assignedAt = LocalDateTime.now(); l.assignedBy = by;
        links.save(l);
        String name = employees.findById(employeeId).map(Employee::getFullName).orElse("The employee");
        return name + " was moved to " + (to.getJobOrderNumber() == null ? "JO #" + to.getId() : to.getJobOrderNumber()) + ".";
    }

    /** Takes an employee off the crew; their pay is then charged to the office until they are put on a job order. */
    @Transactional
    public String remove(Long jobId, Long employeeId) {
        var staff = office.findByJobOrderIdAndEmployeeId(jobId, employeeId).orElse(null);
        if (staff != null) {
            office.delete(staff);
            return employees.findById(employeeId).map(Employee::getFullName).orElse("The employee");
        }
        EmployeeJob l = links.findById(employeeId).filter(x -> jobId.equals(x.jobOrderId))
                .orElseThrow(() -> new IllegalArgumentException("That person is not on this crew."));
        links.delete(l);
        return employees.findById(employeeId).map(Employee::getFullName).orElse("The employee");
    }

    /** Frees the crew of a finished job order, so their pay stops being charged to it. Returns how many were freed. */
    @Transactional
    public int release(Long jobId) {
        List<EmployeeJob> l = links.findByJobOrderId(jobId);
        links.deleteAll(l);
        office.deleteAll(office.findByJobOrderId(jobId));
        return l.size();
    }
}
