#ifndef SHRINCS_CORE_H
#define SHRINCS_CORE_H

#ifdef __cplusplus
extern "C" {
#endif

/// Answers one JSON request, `{"ok": ...}` or `{"error": "..."}`.
/// Free the answer with `shrincs_free`. Blocks while it asks the server.
char *shrincs_call(const char *request);

/// Frees an answer from `shrincs_call`.
void shrincs_free(char *answer);

#ifdef __cplusplus
}
#endif

#endif
