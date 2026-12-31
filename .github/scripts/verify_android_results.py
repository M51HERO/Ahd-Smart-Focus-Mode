"""Require complete, passing instrumentation evidence before accepting CI."""

from pathlib import Path
import xml.etree.ElementTree as ET

REQUIRED_TESTS_BY_CLASS = {
    "io.github.m51hero.covenant.GuardSimulationCardTest": {
        "exemptionCancelsPendingRecommendationAndResetAndReopenStartFresh",
    },
    "io.github.m51hero.covenant.ThresholdPanelTest": {
        "manualStudyUsesOnlyLabelledProbesAndResetsForValidation",
    },
    "io.github.m51hero.covenant.GuardianRuntimeTest": {
        "guardianButtonsStartAndIntentionallyStopTheForegroundService",
        "heartbeatNotificationStopsWithoutStartingCameraOrLeavingMonitoringEnabled",
        "mainActivityLaunchesWithAnAttachedContext",
        "tabsAndDisplayPreferencesSurviveRecreation",
        "mainActivityRecreatesAndLoadsPersistedHeartbeat",
        "cancelledPermissionResultDoesNotStartGuardian",
        "cancelledCameraPermissionDoesNotActivateVisiblePreview",
        "freshHeartbeatKeepsGuardianRunningWithoutAStaleAlert",
        "staleHeartbeatMarksGuardianStoppedAndPostsAnAlert",
        "repeatedStaleChecksAreIdempotentForTheSameHeartbeat",
        "disabledMonitorDoesNotReportAnIntentionallyStoppedService",
    },
    "io.github.m51hero.covenant.PairingCredentialStoreTest": {
        "savesAndReopensEncryptedCredentials",
        "replacementIsAtomicAndClearRemovesTheCurrentGeneration",
        "tamperedCiphertextFailsClosed",
        "wrongAssociatedDataFailsClosed",
        "rejectsInvalidUriAndLengthsBeforeAnyWrite",
    },
    "io.github.m51hero.covenant.FaceIdentityStoreTest": {
        "alignmentV2RejectsV1GalleryButPreservesItUntilDelayedConfirmation",
        "interchangeableGuardBackendRequiresMatchingGalleryAndClosesRejectedPipeline",
        "encryptedOwnerTemplateProducesOwnerAndNotOwnerDecisions",
        "missingOrInvalidEmbeddingIsUnverifiable",
        "templatesFromDifferentModelContractsAreUnverifiable",
        "enrolledGalleryUsesBestMatchAndCannotBeReplaced",
        "faceUiKeepsEnrollmentAndVerificationDisabledUntilPipelineIsReady",
        "deletionRequiresBothDeadlinesAndExplicitConfirmationForEachGallery",
        "deletionRestartsAfterClockChangesAndCanBeCancelledWithoutBootTime",
        "removalSettingsRequestAndCancelKeepTheOwnerEnrolled",
    },
    "io.github.m51hero.covenant.FaceModelArtifactsTest": {
        "privateImportVerifiesBothFilesBeforeReplacingEither",
        "modifiedImportCannotReachOnnxRuntime",
        "pipelineRequiresBothPinnedAssets",
        "catalogPinsImmutableSourcesLicensesAndFileDigests",
        "streamingIntegrityCheckAcceptsExactBytes",
        "streamingIntegrityCheckRejectsModifiedAndTruncatedBytes",
    },
    "io.github.m51hero.covenant.PhoneBridgeStoreTest": {
        "committedExemptionCancelsQueuedRecommendationUntilLocalMidnight",
        "timersUpgradeIndependentlyAndRespectBothDeadlines",
        "timerRelaxationsRejectInvalidInputAndRestartOnClockChanges",
        "hoursPersistAndOnlyLoseCoverageAfterFullDelay",
        "planStatusUsesOnlyTodaysStoredCommitment",
        "rebootAndWallJumpRestartPendingRelaxations",
        "exceptionBookingsRespectDelayQuotaAndLocalMidnight",
        "upgradeRetainsFrozenPlanZoneSequenceAndAcknowledgement",
        "persistsSequenceNonceAndFrozenCommitmentAcrossReopenAndRepair",
        "grantAndReplayLedgerRollbackWhenStoringTheGrantEventFails",
        "cancellingZoneChangeAndSystemZoneBroadcastPreserveManifestAndRevokeExemption",
        "delaysZoneChangeWhileDestinationDateHasEarlierCommitment",
        "timeZoneDeadlineReflectsBothClocksAndRestartsAfterReboot",
    },
}
REQUIRED_TESTS = set().union(*REQUIRED_TESTS_BY_CLASS.values())
TEST_CLASS = "io.github.m51hero.covenant.GuardianRuntimeTest"


def verify(directory: Path) -> set[str]:
    reports = sorted(directory.rglob("TEST-*.xml"))
    if not reports:
        raise ValueError("No Android instrumented test XML reports were produced.")
    names_by_class = {classname: set() for classname in REQUIRED_TESTS_BY_CLASS}
    for path in reports:
        root = ET.parse(path).getroot()
        for suite in root.iter("testsuite"):
            if any(int(suite.get(key, "0")) for key in ("failures", "errors", "skipped")):
                raise ValueError(f"Android test suite did not pass: {path}")
        for case in root.iter("testcase"):
            name = case.get("name", "<unnamed>")
            if any(case.find(tag) is not None for tag in ("failure", "error", "skipped")):
                raise ValueError(f"Android test did not pass: {name} ({path})")
            classname = case.get("classname")
            if classname in names_by_class:
                names_by_class[classname].add(name)
    missing = {
        f"{classname}::{name}"
        for classname, required in REQUIRED_TESTS_BY_CLASS.items()
        for name in required - names_by_class[classname]
    }
    if missing:
        raise ValueError(f"Missing required Android tests: {', '.join(sorted(missing))}")
    return set().union(*names_by_class.values())


if __name__ == "__main__":
    try:
        result = verify(Path("android/app/build/outputs/androidTest-results"))
    except (ValueError, ET.ParseError, OSError) as error:
        raise SystemExit(str(error)) from error
    print(f"Verified {len(result)} required passing Android tests: {', '.join(sorted(result))}")
