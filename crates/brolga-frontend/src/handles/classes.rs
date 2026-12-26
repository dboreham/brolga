//! The loaded classes as a lookup sees them: who is a subclass or nest mate of whom.

use rustc_hash::{FxHashMap, FxHashSet};

use ristretto_classfile::{ClassFile, attributes::Attribute};

use crate::{FrontendError, hierarchy::ClassInfo};

const OBJECT: &str = "java/lang/Object";

/// Every loaded class, by name.
pub(crate) struct Classes<'a> {
    pub(crate) loaded: FxHashMap<&'a str, &'a ClassInfo>,
    pub(crate) builtin: FxHashMap<String, ClassInfo>,
    /// The nest host of each program class that names one.
    pub(crate) nest_hosts: FxHashMap<String, String>,
}

pub(crate) fn package(class: &str) -> &str {
    let class = class.trim_start_matches('[');
    class.rsplit_once('/').map_or("", |(package, _)| package)
}

impl Classes<'_> {
    pub(crate) fn get(&self, name: &str) -> Option<&ClassInfo> {
        self.loaded
            .get(name)
            .copied()
            .or_else(|| self.builtin.get(name))
    }

    pub(crate) fn nest<'b>(&'b self, class: &'b str) -> &'b str {
        self.nest_hosts.get(class).map_or(class, String::as_str)
    }

    pub(crate) fn is_subclass(&self, class: &str, of: &str) -> bool {
        let mut current = Some(class);
        while let Some(name) = current {
            if name == of {
                return true;
            }
            current = self.get(name).and_then(|info| info.super_name.as_deref());
        }
        false
    }

    /// Every interface of `class` and of its superclasses, nearer ones first.
    pub(crate) fn interfaces(&self, class: &str) -> Vec<String> {
        let mut queue = Vec::new();
        let mut seen = FxHashSet::default();
        let mut current = Some(class.to_owned());
        while let Some(name) = current {
            let Some(info) = self.get(&name) else { break };
            queue.extend(info.interfaces.iter().cloned());
            current = info.super_name.clone();
        }
        let mut at = 0;
        let mut found = Vec::new();
        while at < queue.len() {
            let name = queue[at].clone();
            at += 1;
            if !seen.insert(name.clone()) {
                continue;
            }
            if let Some(info) = self.get(&name) {
                queue.extend(info.interfaces.iter().cloned());
            }
            found.push(name);
        }
        found
    }

    /// The classes and interfaces a method of `class` is searched in, in order.
    pub(crate) fn search_order(&self, class: &str) -> Vec<String> {
        if class.starts_with('[') {
            return vec![OBJECT.to_owned()];
        }
        let is_interface = self.get(class).is_some_and(|info| info.is_interface);
        let mut order = Vec::new();
        if is_interface {
            order.push(class.to_owned());
            order.push(OBJECT.to_owned());
        } else {
            let mut current = Some(class.to_owned());
            while let Some(name) = current {
                current = self.get(&name).and_then(|info| info.super_name.clone());
                order.push(name);
            }
        }
        order.extend(self.interfaces(class));
        order
    }

    /// Whether a lookup of `lookup` may name `class` at all.
    pub(crate) fn class_accessible(&self, class: &str, lookup: &str) -> bool {
        let element = class.trim_start_matches('[');
        let element = element
            .strip_prefix('L')
            .and_then(|e| e.strip_suffix(';'))
            .filter(|_| class.starts_with('['))
            .unwrap_or(element);
        match self.get(element) {
            Some(info) => info.is_public || package(element) == package(lookup),
            None => true,
        }
    }
}

/// The nest host that `cf` names, if it names one.
pub(crate) fn nest_host(cf: &ClassFile) -> Result<Option<(String, String)>, FrontendError> {
    let cp = &cf.constant_pool;
    for attribute in &cf.attributes {
        if let Attribute::NestHost {
            host_class_index, ..
        } = attribute
        {
            return Ok(Some((
                cf.class_name()?.to_rust_string(),
                cp.try_get_class(*host_class_index)?.to_rust_string(),
            )));
        }
    }
    Ok(None)
}
