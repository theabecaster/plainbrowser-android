(() => {
  const PKC = window.PublicKeyCredential;
  if (!PKC) return;
  const apply = Reflect.apply;
  const dispatch = EventTarget.prototype.dispatchEvent;
  const Custom = CustomEvent;
  const Refusal = DOMException;
  const replace = (owner, name, apply) => {
    const original = owner[name];
    if (typeof original !== 'function') return;
    try {
      Object.defineProperty(owner, name, {
        value: new Proxy(original, { apply }), configurable: true, writable: true,
      });
    } catch (e) {}
  };
  const no = () => Promise.resolve(false);
  replace(PKC, 'isUserVerifyingPlatformAuthenticatorAvailable', no);
  replace(PKC, 'isConditionalMediationAvailable', no);
  const off = ['passkeyPlatformAuthenticator', 'userVerifyingPlatformAuthenticator',
    'hybridTransport', 'conditionalGet', 'conditionalCreate', 'conditionalMediation'];
  replace(PKC, 'getClientCapabilities', (target, self, args) =>
    apply(target, self, args).then((capabilities) => {
      for (const key of off) if (key in capabilities) capabilities[key] = false;
      return capabilities;
    }));
  // On the prototype: a property set on the `navigator.credentials` object itself is lost
  // when JavaScriptCore collects and remakes that DOM wrapper (measured: about half the
  // time on a fresh page), and WebKit's own `get` then runs.
  const credentials = window.CredentialsContainer && CredentialsContainer.prototype;
  if (!credentials) return;
  const refuse = (target, self, args) => {
    const options = args[0];
    if (!options || !options.publicKey || options.mediation === 'conditional'
      || (options.signal && options.signal.aborted)) {
      return apply(target, self, args);
    }
    apply(dispatch, document, [new Custom('plain-passkey-{{token}}')]);
    return Promise.reject(new Refusal('Passkeys are not available in this browser yet.', 'NotAllowedError'));
  };
  replace(credentials, 'get', refuse);
  replace(credentials, 'create', refuse);
})();