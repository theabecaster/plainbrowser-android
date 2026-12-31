  // What lies at a place, into open shadow roots, and what holds an element. Put into the scripts in the place of HIT.
  const hit = (x, y) => {
    let root = document, found = null;
    for (;;) {
      const next = root.elementFromPoint(x, y);
      if (!next || next === found || next.getRootNode() !== root) return found;
      found = next;
      if (!found.shadowRoot) return found;
      root = found.shadowRoot;
    }
  };
  const above = (node) => {
    const parent = node.assignedSlot || node.parentNode;
    return parent instanceof ShadowRoot ? parent.host : parent instanceof Element ? parent : null;
  };
