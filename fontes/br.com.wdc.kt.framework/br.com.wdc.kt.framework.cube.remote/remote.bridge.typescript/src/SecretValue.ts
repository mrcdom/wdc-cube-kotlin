/**
 * A sensitive form value (a password), kept as typed until its request goes out: it is ciphered then, with the key of
 * the socket it goes on. A request sent again on a new socket (the first one dropped before the answer) is ciphered
 * again with the new key, which is the only one the host can read it with.
 */
export class SecretValue {
  constructor(readonly text: string) {}

  /** Never sent as it is: the request ciphers it first. */
  toJSON(): never {
    throw new Error('A secret form value goes out only ciphered')
  }
}
