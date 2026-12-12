// Copyright 2026 The spake2-boringssl Authors
// SPDX-License-Identifier: Apache-2.0
//
// Interoperability helper: one side of a SPAKE2 exchange using BoringSSL's
// own SPAKE2_* functions, driven over stdin/stdout by the Kotlin tests.
//
//   bssl_spake2 <alice|bob> <my_name> <their_name> <password>
//   prints: our message (hex), then reads the peer's message (hex) from
//   stdin, then prints the 64-byte key (hex) or "error".
//
// Build: see interop/README.md.

#include <openssl/curve25519.h>
#include <stdio.h>
#include <string.h>

static int from_hex(const char *s, uint8_t *out, size_t n) {
  for (size_t i = 0; i < n; i++) {
    unsigned v;
    if (sscanf(s + 2 * i, "%2x", &v) != 1) return 0;
    out[i] = (uint8_t)v;
  }
  return 1;
}

static void print_hex(const uint8_t *b, size_t n) {
  for (size_t i = 0; i < n; i++) printf("%02x", b[i]);
  printf("\n");
  fflush(stdout);
}

int main(int argc, char **argv) {
  if (argc != 5) {
    fprintf(stderr, "usage: %s <alice|bob> <my_name> <their_name> <password>\n", argv[0]);
    return 2;
  }
  enum spake2_role_t role = strcmp(argv[1], "alice") == 0 ? spake2_role_alice : spake2_role_bob;
  SPAKE2_CTX *ctx = SPAKE2_CTX_new(role, (const uint8_t *)argv[2], strlen(argv[2]),
                                   (const uint8_t *)argv[3], strlen(argv[3]));
  if (ctx == NULL) return 1;

  uint8_t msg[SPAKE2_MAX_MSG_SIZE];
  size_t msg_len;
  if (!SPAKE2_generate_msg(ctx, msg, &msg_len, sizeof(msg), (const uint8_t *)argv[4], strlen(argv[4]))) {
    printf("error\n");
    return 1;
  }
  print_hex(msg, msg_len);

  char line[256];
  uint8_t peer[32];
  if (fgets(line, sizeof(line), stdin) == NULL || !from_hex(line, peer, sizeof(peer))) {
    printf("error\n");
    return 1;
  }
  uint8_t key[64];
  size_t key_len;
  if (!SPAKE2_process_msg(ctx, key, &key_len, sizeof(key), peer, sizeof(peer))) {
    printf("error\n");
    return 1;
  }
  print_hex(key, key_len);
  SPAKE2_CTX_free(ctx);
  return 0;
}
