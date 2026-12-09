import { getApps, initializeApp } from "firebase-admin/app";
import { FieldValue, getFirestore, Timestamp } from "firebase-admin/firestore";
import { logger } from "firebase-functions";
import { HttpsError, onCall } from "firebase-functions/v2/https";

if (getApps().length === 0) {
  initializeApp();
}

const db = getFirestore();
const LOCK_EXPIRY_MS = 3 * 60 * 1000;

export const deleteSubjectSafely = onCall({ region: "us-central1", timeoutSeconds: 120 }, async (request) => {
  const uid = request.auth?.uid;
  if (!uid) {
    throw new HttpsError("unauthenticated", "Inicia sesión para eliminar una materia.");
  }

  const orgId = request.data?.orgId;
  const subjectId = request.data?.subjectId;
  if (!isDocumentId(orgId) || !isDocumentId(subjectId)) {
    throw new HttpsError("invalid-argument", "La organización o la materia no son válidas.");
  }

  const organization = db.collection("organizations").doc(orgId);
  const member = await organization.collection("members").doc(uid).get();
  if (!member.exists || member.get("rol") !== "Coordinación") {
    throw new HttpsError("permission-denied", "Solo Coordinación puede eliminar materias.");
  }

  const subject = organization.collection("subjects").doc(subjectId);
  let lockAcquired = false;
  let deleted = false;

  try {
    await db.runTransaction(async (transaction) => {
      const snapshot = await transaction.get(subject);
      if (!snapshot.exists) {
        throw new HttpsError("not-found", "La materia ya no existe.");
      }
      if (snapshot.get("deleting") === true) {
        const deletingAt = snapshot.get("deletingAt");
        const isCurrentLock = deletingAt instanceof Timestamp
          && Date.now() - deletingAt.toMillis() <= LOCK_EXPIRY_MS;
        if (isCurrentLock) {
          throw new HttpsError("failed-precondition", "La materia ya se está eliminando.");
        }
      }
      transaction.update(subject, { deleting: true, deletingAt: FieldValue.serverTimestamp() });
    });
    lockAcquired = true;

    const [grades, activities, history] = await Promise.all([
      subject.collection("grades").limit(1).get(),
      subject.collection("activities").limit(1).get(),
      subject.collection("history").limit(1).get(),
    ]);

    if (!grades.empty) {
      throw new HttpsError("failed-precondition", "No se puede eliminar una materia con notas registradas.");
    }
    if (!activities.empty) {
      throw new HttpsError(
        "failed-precondition",
        "Pide al docente asignado que elimine primero las actividades de esta materia.",
      );
    }
    if (!history.empty) {
      throw new HttpsError("failed-precondition", "No se puede eliminar una materia con historial de notas.");
    }

    await subject.delete();
    deleted = true;
    return { deleted: true };
  } catch (error) {
    if (lockAcquired && !deleted) {
      try {
        await subject.update({ deleting: false, deletingAt: FieldValue.delete() });
      } catch (unlockError) {
        logger.error("No se pudo liberar el bloqueo de borrado de la materia.", {
          orgId,
          subjectId,
          error: unlockError,
        });
      }
    }

    if (error instanceof HttpsError) {
      throw error;
    }
    logger.error("Falló el borrado seguro de la materia.", { orgId, subjectId, error });
    throw new HttpsError("internal", "No fue posible verificar o eliminar la materia.");
  }
});

function isDocumentId(value: unknown): value is string {
  return typeof value === "string" && value.trim().length > 0 && !value.includes("/");
}
