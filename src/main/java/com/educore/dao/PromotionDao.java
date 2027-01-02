package com.educore.dao;

import com.educore.DatabaseConnection;
import com.educore.exception.ValidationException;
import com.educore.model.Enrollment;
import com.educore.model.EnrollmentStatus;
import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Objects;

/**
 * JDBC DAO for executing the Oracle PL/SQL {@code PROMOTE_STUDENT_SEMESTER} stored procedure
 * inside a Java-controlled single-connection transaction.
 *
 * <p>Concurrency note: {@code PROMOTE_STUDENT_SEMESTER} locks the target {@code students} row
 * and current active {@code enrollments} row with {@code FOR UPDATE}, while reading the target
 * {@code semesters} row without {@code FOR UPDATE}. {@link SemesterDao#update} rejects edits
 * once any enrollment references a semester, and this DAO verifies the joined active enrollment
 * on the same connection before committing. Full serialization against a concurrent edit on an
 * unreferenced target semester requires adding {@code FOR UPDATE} to the procedure's target
 * semester lookup in coordination with the database team (preserving {@code students -> semesters}
 * lock order).
 */
public class PromotionDao {

    static final String PROMOTE_PROCEDURE_CALL = "{ call PROMOTE_STUDENT_SEMESTER(?, ?, ?) }";

    public PromotionDao() {
    }

    public Enrollment promoteStudent(
            Long studentId,
            Long targetSemesterId,
            Long applicationUserId) throws SQLException {
        return promoteStudent(
            DatabaseConnection::getConnection,
            studentId,
            targetSemesterId,
            applicationUserId
        );
    }

    Enrollment promoteStudent(
            JdbcTransactionSupport.ConnectionSupplier connectionSupplier,
            Long studentId,
            Long targetSemesterId,
            Long applicationUserId) throws SQLException {
        if (studentId == null || studentId <= 0) {
            throw new ValidationException("A valid student ID is required.");
        }
        if (targetSemesterId == null || targetSemesterId <= 0) {
            throw new ValidationException("A valid target semester ID is required.");
        }
        if (applicationUserId == null || applicationUserId <= 0) {
            throw new ValidationException("A valid authenticated user ID is required.");
        }

        return JdbcTransactionSupport.executeInNewTransaction(connectionSupplier, conn -> {
            executePromotionProcedure(conn, studentId, targetSemesterId, applicationUserId);

            Enrollment promoted = findSingleActiveEnrollment(conn, studentId);
            verifyPromotedEnrollment(promoted, studentId, targetSemesterId);
            return promoted;
        });
    }

    private static void executePromotionProcedure(
            Connection db,
            long studentId,
            long targetSemesterId,
            long applicationUserId) throws SQLException {
        try (CallableStatement call = db.prepareCall(PROMOTE_PROCEDURE_CALL)) {
            call.setLong(1, studentId);
            call.setLong(2, targetSemesterId);
            call.setLong(3, applicationUserId);
            call.execute();
        }
    }

    private static Enrollment findSingleActiveEnrollment(Connection db, long studentId) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(EnrollmentDao.FIND_ACTIVE_BY_STUDENT_ID_SQL)) {
            stmt.setLong(1, studentId);
            try (ResultSet rows = stmt.executeQuery()) {
                if (!rows.next()) {
                    throw new SQLException("Promoted active enrollment could not be retrieved before commit.");
                }
                Enrollment promoted = EnrollmentDao.mapRow(rows);
                if (rows.next()) {
                    throw new SQLException(
                        "Expected exactly one ACTIVE enrollment after promotion, but found multiple."
                    );
                }
                return promoted;
            }
        }
    }

    private static void verifyPromotedEnrollment(
            Enrollment promoted,
            long expectedStudentId,
            long expectedTargetSemesterId) throws SQLException {
        if (promoted.enrollmentId() == null || promoted.enrollmentId() <= 0) {
            throw new SQLException("Promoted enrollment has a missing or invalid enrollment_id.");
        }
        if (!Objects.equals(promoted.studentId(), expectedStudentId)) {
            throw new SQLException("Promoted enrollment student_id does not match requested student.");
        }
        if (!Objects.equals(promoted.semesterId(), expectedTargetSemesterId)) {
            throw new SQLException("Promoted enrollment semester_id does not match target semester.");
        }
        if (promoted.status() != EnrollmentStatus.ACTIVE) {
            throw new SQLException("Promoted enrollment does not have ACTIVE status.");
        }
    }
}
