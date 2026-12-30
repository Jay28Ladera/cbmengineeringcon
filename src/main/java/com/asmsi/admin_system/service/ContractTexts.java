package com.asmsi.admin_system.service;

import com.asmsi.admin_system.entity.HrContractTemplate;
import com.asmsi.admin_system.repository.HrContractTemplateRepository;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The wording contracts start from. The built-in texts are only in the program, so the website and the office server have the
 * same ones without copying; once CBM changes one, its own wording is saved with the same code and used instead.
 */
@Component
public class ContractTexts {

    public record Text(String code, String party, String name, String body, boolean builtIn, HrContractTemplate own) {}

    /** What a text may contain, and what is put there. */
    public static final Map<String, String> FIELDS = new LinkedHashMap<>();
    static {
        FIELDS.put("name", "Employee or subcontractor"); FIELDS.put("address", "Their address"); FIELDS.put("position", "Position"); FIELDS.put("department", "Department");
        FIELDS.put("pay", "Pay, e.g. ₱600.00 per day"); FIELDS.put("project", "Job order and project"); FIELDS.put("scope", "Scope of work"); FIELDS.put("amount", "Subcontract price");
        FIELDS.put("downpayment", "Downpayment %"); FIELDS.put("retention", "Retention %"); FIELDS.put("start", "Start date"); FIELDS.put("end", "End date"); FIELDS.put("reportsTo", "Who the employee reports to");
        FIELDS.put("today", "Date the contract was made"); FIELDS.put("company", "CBM's registered name"); FIELDS.put("companyAddress", "CBM's address"); FIELDS.put("signatory", "CBM's signatory"); FIELDS.put("signatoryTitle", "Their position");
    }
    private static final Pattern FIELD = Pattern.compile("\\{\\{\\s*(\\w+)\\s*}}");
    public static final String BLANK = "____________________";

    private final HrContractTemplateRepository own;
    public ContractTexts(HrContractTemplateRepository own) { this.own = own; }

    public List<Text> all() {
        Map<String, HrContractTemplate> saved = new LinkedHashMap<>();
        own.findAll().forEach(t -> saved.put(t.code, t));
        List<Text> out = new ArrayList<>();
        for (Text b : BUILT_IN) {
            HrContractTemplate o = saved.remove(b.code());
            out.add(o == null ? b : new Text(b.code(), b.party(), o.name, o.body, true, o));
        }
        saved.values().forEach(o -> out.add(new Text(o.code, o.party, o.name, o.body, false, o)));
        return out;
    }
    public Optional<Text> find(String code) { return all().stream().filter(t -> t.code().equals(code)).findFirst(); }

    /** Fills in the text; what is not known becomes a blank line to complete. */
    public static String fill(String body, Map<String, String> values) {
        Matcher m = FIELD.matcher(body);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String v = values.get(m.group(1));
            m.appendReplacement(sb, Matcher.quoteReplacement(v == null || v.isBlank() ? BLANK : v.trim()));
        }
        return m.appendTail(sb).toString();
    }

    // ---- rates: only administrators see them, so HR gets the contract without the amounts

    public static final String RATE_HIDDEN = "[rate hidden]";
    private static final Pattern RATE = Pattern.compile("(?i)(?:(?:₱|\\bphp|\\bp)\\s?)?\\d[\\d,]*(?:\\.\\d+)?(?:\\s*pesos)?\\s*(?:per|an?|/)\\s*(?:day|month|hour|week|year|cut-?off)\\b|(?:₱|\\bphp)\\s?\\d[\\d,]*(?:\\.\\d+)?|\\b\\d[\\d,]*(?:\\.\\d+)?\\s*pesos\\b");

    public static String hideRates(String body) { return RATE.matcher(body).replaceAll(Matcher.quoteReplacement(RATE_HIDDEN)); }

    /** Puts the amounts of the saved text back where the edited text still says [rate hidden], in the same order. */
    public static String restoreRates(String saved, String edited) {
        List<String> rates = RATE.matcher(saved).results().map(java.util.regex.MatchResult::group).toList();
        Matcher m = Pattern.compile(Pattern.quote(RATE_HIDDEN)).matcher(edited);
        StringBuilder sb = new StringBuilder();
        int i = 0;
        while (m.find()) { if (i < rates.size()) m.appendReplacement(sb, Matcher.quoteReplacement(rates.get(i))); i++; }
        if (i != rates.size()) throw new IllegalArgumentException("Keep every " + RATE_HIDDEN + " in the text. Only an administrator can change the rate.");
        return m.appendTail(sb).toString();
    }

    /** No end date was given: the text says it lasts until the project is done, not "ends on ____". */
    public static String openEnded(String body) {
        return body.replace("is expected to be completed on {{end}}", "continues until the project is completed").replaceAll("\\{\\{\\s*end\\s*}}", "the completion of the project");
    }

    /** Adds who the employee reports to under the first heading, unless the template has its own place for it. */
    public static String reportsTo(String body) {
        if (body.matches("(?s).*\\{\\{\\s*reportsTo\\s*}}.*")) return body;
        String line = "The Employee reports to {{reportsTo}}.";
        Matcher m = Pattern.compile("(?m)^\\s*1\\.\\s\\S.*\\R(.+)$").matcher(body);
        return m.find() ? body.substring(0, m.end()) + " " + line + body.substring(m.end()) : body + "\n\n" + line;
    }

    private static final String EMPLOYEE_START = """
            This contract is made on {{today}} between:

            {{company}}, with address at {{companyAddress}}, represented by {{signatory}}, {{signatoryTitle}} (the "Employer"); and

            {{name}}, of legal age, with address at {{address}} (the "Employee").

            The parties agree as follows:
            """;
    private static final String EMPLOYEE_COMMON = """

            3. Pay
            The Employee is paid {{pay}}, on the Employer's regular paydays. Overtime, night work, rest day and holiday pay, service incentive leave and 13th month pay follow the Labor Code and other laws. SSS, PhilHealth, Pag-IBIG and withholding tax are deducted as the law requires.

            4. Work hours and place
            The Employee works eight (8) hours a day, not counting meal breaks, following the schedule given by the Employer, at its office or at any of its project sites.

            5. Duties and conduct
            The Employee does the work of the position with care, follows the Employer's lawful instructions, policies and safety rules, wears the required protective equipment, and takes care of the tools and property entrusted to them.

            6. Confidentiality
            During and after employment, the Employee does not disclose the Employer's prices, client information, plans, records and other confidential information, except when the work or the law requires it.

            7. Personal data
            The Employee's personal information is collected and used for employment, payroll and government reports, and is protected under the Data Privacy Act of 2012.

            8. Discipline
            Violations of company policy are handled with due process: a written notice, a fair chance to explain, and a written decision.
            """;
    private static final String EMPLOYEE_END = """

            10. General
            This contract, together with company policies, is the whole agreement on the employment. Changes must be in writing and signed by both parties. The parties have read and understood this contract and sign it freely.
            """;

    private static final List<Text> BUILT_IN = List.of(
            new Text("PROBATIONARY", "EMPLOYEE", "Probationary employment contract", EMPLOYEE_START + """

                    1. Position
                    The Employee is hired as {{position}}, {{department}}, on probationary status.

                    2. Probationary period
                    The probationary period starts on {{start}} and ends on {{end}}, and does not exceed six (6) months. The standards for regular employment were explained to the Employee at the time of hiring: quality and amount of work, attendance and punctuality, safety, honesty, and working well with others. The Employee is evaluated on these before the period ends.
                    """ + EMPLOYEE_COMMON + """

                    9. End of employment
                    Employment may end during the probationary period for a just or authorized cause, or when the Employee does not meet the standards above, following the notice required by law. An Employee allowed to work after the period becomes a regular employee. The Employee may resign with thirty (30) days' written notice and returns all company property before clearance.
                    """ + EMPLOYEE_END, true, null),
            new Text("REGULAR", "EMPLOYEE", "Regular employment contract", EMPLOYEE_START + """

                    1. Position
                    The Employee is hired as {{position}}, {{department}}.

                    2. Regular employment
                    The Employee is a regular employee starting {{start}}, with security of tenure under the law.
                    """ + EMPLOYEE_COMMON + """

                    9. End of employment
                    Employment ends only for a just or authorized cause and with due process, or when the Employee resigns with thirty (30) days' written notice. The Employee returns all company property before clearance.
                    """ + EMPLOYEE_END, true, null),
            new Text("PROJECT", "EMPLOYEE", "Project-based employment contract", EMPLOYEE_START + """

                    1. Position and project
                    The Employee is hired as {{position}} for this project only: {{project}}. The Employee's work on it: {{scope}}.

                    2. Length of the project
                    The work starts on {{start}} and is expected to be completed on {{end}}. The Employee was told of the project, its scope and its expected length at the time of hiring. Employment ends when the project, or the phase the Employee was hired for, is completed.
                    """ + EMPLOYEE_COMMON + """

                    9. End of employment
                    Employment ends upon completion of the project or phase, which the Employer reports to the Department of Labor and Employment as required, or earlier for a just or authorized cause and with due process. The Employee may resign with thirty (30) days' written notice and returns all company property before clearance.
                    """ + EMPLOYEE_END, true, null),
            new Text("SUBCONTRACT", "SUBCON", "Subcontract agreement", """
                    This agreement is made on {{today}} between:

                    {{company}}, with address at {{companyAddress}}, represented by {{signatory}}, {{signatoryTitle}} (the "Contractor"); and

                    {{name}}, with address at {{address}} (the "Subcontractor").

                    The parties agree as follows:

                    1. Project and scope of work
                    The Subcontractor does the following work for the project {{project}}: {{scope}}. The work follows the approved plans, specifications and instructions of the Contractor.

                    2. Schedule
                    The work starts on {{start}} and is completed on or before {{end}}. The Subcontractor informs the Contractor in writing right away of anything that may delay it.

                    3. Contract price and payment
                    The contract price is {{amount}}. A downpayment of {{downpayment}} may be paid at the start and is recovered from the progress billings. The rest is paid by progress billing, based on work verified by the Contractor, less a retention of {{retention}} and the taxes required by law. The retention is released after the work is accepted and any defects are corrected.

                    4. Workers of the Subcontractor
                    The Subcontractor is an independent business. It hires, supervises and pays its own workers, gives them the wages and benefits required by law, and pays their SSS, PhilHealth and Pag-IBIG contributions. It gives the Contractor proof of these when asked.

                    5. Safety
                    The Subcontractor follows the occupational safety and health law and the Contractor's site safety rules, provides its workers with protective equipment, attends toolbox meetings, and reports every accident to the Contractor right away.

                    6. Materials, tools and damage
                    Unless agreed in writing, the Subcontractor provides the tools and consumables for its work. It answers for loss or damage caused by it or its workers.

                    7. Changes
                    Additional or deductive work is done only with the Contractor's written approval of its price and time.

                    8. Quality and warranty
                    The Subcontractor corrects, at its own cost, defective work found during the project and within one (1) year after acceptance.

                    9. No assignment
                    The Subcontractor does not pass the work to another without the Contractor's written consent.

                    10. Ending the agreement
                    The Contractor may end this agreement in writing when the Subcontractor abandons or seriously delays the work, does unsafe or defective work and does not correct it after written notice, or breaks the law. Work properly done until then is paid, less the cost of correcting or completing the rest.

                    11. Disputes
                    The parties first try to settle any dispute by talking. If this fails, it is brought before the proper courts or arbitration body as the law provides.

                    12. General
                    This is the whole agreement on the work. Changes must be in writing and signed by both parties. The parties have read and understood this agreement and sign it freely.
                    """, true, null));
}
