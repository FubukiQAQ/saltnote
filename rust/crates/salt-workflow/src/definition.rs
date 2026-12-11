use salt_types::{SaltError, SaltResult, StudyDraftParams};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::collections::{BTreeMap, BTreeSet, HashMap, HashSet};

pub const DEFAULT_TEMPLATE_ID: &str = "builtin.pdf_study_notes_and_cards";
pub const SOURCE_NODE: &str = "pdf.source";
pub const EXTRACT_NODE: &str = "pdf.extract";
pub const DRAFT_NODE: &str = "study.draft";

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct WorkflowDefinition {
    pub schema_version: u32,
    pub template_id: String,
    pub name: String,
    pub description: String,
    pub revision: u32,
    pub is_builtin: bool,
    pub nodes: Vec<WorkflowNode>,
    pub edges: Vec<WorkflowEdge>,
    #[serde(default)]
    pub layout: Option<WorkflowEditorLayout>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct WorkflowEditorLayout {
    #[serde(default)]
    pub nodes: BTreeMap<String, WorkflowNodeLayout>,
    #[serde(default = "default_zoom")]
    pub zoom: f64,
}

fn default_zoom() -> f64 {
    1.0
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct WorkflowNodeLayout {
    pub x: f64,
    pub y: f64,
    #[serde(default)]
    pub collapsed: bool,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct WorkflowNode {
    pub node_id: String,
    pub node_type: String,
    pub node_version: u32,
    #[serde(default = "empty_params")]
    pub params: Value,
}

fn empty_params() -> Value {
    json!({})
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct WorkflowEdge {
    pub from_node_id: String,
    pub from_port: String,
    pub to_node_id: String,
    pub to_port: String,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
pub enum PortDataType {
    PdfSource,
    PageTextSet,
    StudyDraftBundle,
}

#[derive(Debug, Clone, Serialize)]
pub struct PortDescriptor {
    pub name: &'static str,
    pub data_type: PortDataType,
    pub required: bool,
}

#[derive(Debug, Clone, Serialize)]
pub struct NodeDescriptor {
    pub node_type: &'static str,
    pub node_version: u32,
    pub inputs: Vec<PortDescriptor>,
    pub outputs: Vec<PortDescriptor>,
    pub parameter_schema: Value,
    pub uses_model: bool,
}

pub fn node_descriptors() -> Vec<NodeDescriptor> {
    let port = |name, data_type| PortDescriptor {
        name,
        data_type,
        required: true,
    };
    let source = port("source", PortDataType::PdfSource);
    let pages = port("pages", PortDataType::PageTextSet);
    vec![
        NodeDescriptor {
            node_type: SOURCE_NODE,
            node_version: 1,
            inputs: vec![],
            outputs: vec![source.clone()],
            parameter_schema: json!({"type": "object", "additionalProperties": false}),
            uses_model: false,
        },
        NodeDescriptor {
            node_type: EXTRACT_NODE,
            node_version: 1,
            inputs: vec![source],
            outputs: vec![pages.clone()],
            parameter_schema: json!({"type": "object", "additionalProperties": false, "properties": {
                "page_range": { "type": ["string", "null"], "description": "One-based inclusive ranges, for example 1,3-5. Null selects the whole PDF." }
            }}),
            uses_model: false,
        },
        NodeDescriptor {
            node_type: DRAFT_NODE,
            node_version: 1,
            inputs: vec![pages],
            outputs: vec![port("bundle", PortDataType::StudyDraftBundle)],
            parameter_schema: json!({"type": "object", "additionalProperties": false, "properties": {
                "output_language": {"type": "string", "maxLength": 80, "default": "follow_ui"},
                "card_style": {"enum": ["qa", "cloze", "concept"], "default": "qa"},
                "card_count": {"type": "integer", "minimum": 0, "maximum": 30, "default": 5},
                "include_notes": {"type": "boolean", "default": true},
                "include_cards": {"type": "boolean", "default": true}
            }}),
            uses_model: true,
        },
    ]
}

pub fn builtin_templates() -> Vec<WorkflowDefinition> {
    [
        (DEFAULT_TEMPLATE_ID, "PDF study notes and cards", true, true),
        ("builtin.pdf_notes_only", "PDF study notes", true, false),
        ("builtin.pdf_cards_only", "PDF study cards", false, true),
    ]
    .into_iter()
    .map(
        |(id, name, include_notes, include_cards)| WorkflowDefinition {
            schema_version: 1,
            template_id: id.into(),
            name: name.into(),
            description: "Extract PDF text and generate study materials with source citations."
                .into(),
            revision: 1,
            is_builtin: true,
            nodes: vec![
                node("source", SOURCE_NODE, empty_params()),
                node("extract", EXTRACT_NODE, empty_params()),
                node(
                    "draft",
                    DRAFT_NODE,
                    json!(StudyDraftParams {
                        include_notes,
                        include_cards,
                        card_count: if include_cards { 5 } else { 0 },
                        ..StudyDraftParams::default()
                    }),
                ),
            ],
            edges: vec![
                edge("source", "source", "extract"),
                edge("extract", "pages", "draft"),
            ],
            layout: None,
        },
    )
    .collect()
}

fn node(id: &str, node_type: &str, params: Value) -> WorkflowNode {
    WorkflowNode {
        node_id: id.into(),
        node_type: node_type.into(),
        node_version: 1,
        params,
    }
}

fn edge(from: &str, port: &str, to: &str) -> WorkflowEdge {
    WorkflowEdge {
        from_node_id: from.into(),
        from_port: port.into(),
        to_node_id: to.into(),
        to_port: port.into(),
    }
}

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
pub(crate) struct ExtractParams {
    pub page_range: Option<String>,
}

pub(crate) fn params<T: serde::de::DeserializeOwned>(node: &WorkflowNode) -> SaltResult<T> {
    serde_json::from_value(node.params.clone()).map_err(|e| {
        SaltError::InvalidInput(format!("Invalid parameters for {}: {e}", node.node_id))
    })
}

impl WorkflowDefinition {
    pub(crate) fn node(&self, node_type: &str) -> &WorkflowNode {
        self.nodes
            .iter()
            .find(|node| node.node_type == node_type)
            .expect("validated workflow has each required node")
    }
}

pub fn validate_workflow(definition: &WorkflowDefinition) -> SaltResult<()> {
    let invalid = |message: &str| SaltError::InvalidInput(message.into());
    if definition.schema_version != 1 {
        return Err(invalid("Unsupported workflow schema version"));
    }
    if definition.template_id.trim().is_empty()
        || definition.name.trim().is_empty()
        || definition.revision == 0
        || definition.nodes.len() > 100
        || definition.edges.len() > 100
    {
        return Err(invalid("Invalid workflow metadata or graph size"));
    }
    let descriptors = node_descriptors();
    let mut nodes = HashMap::new();
    for node in &definition.nodes {
        let descriptor = descriptors
            .iter()
            .find(|item| item.node_type == node.node_type && item.node_version == node.node_version)
            .ok_or_else(|| {
                SaltError::InvalidInput(format!(
                    "Unknown node {}@{}",
                    node.node_type, node.node_version
                ))
            })?;
        if node.node_id.trim().is_empty()
            || nodes.insert(node.node_id.as_str(), descriptor).is_some()
        {
            return Err(invalid("Workflow node IDs must be non-blank and unique"));
        }
        match node.node_type.as_str() {
            SOURCE_NODE if node.params != empty_params() => {
                return Err(invalid("pdf.source has no template parameters"))
            }
            EXTRACT_NODE => {
                if let Some(range) = params::<ExtractParams>(node)?.page_range {
                    parse_page_ranges(&range)?;
                }
            }
            DRAFT_NODE => params::<StudyDraftParams>(node)?.validate()?,
            _ => {}
        }
    }

    // Check graph cycles before port types so invalid cyclic graphs get a cycle diagnostic.
    let mut counts: HashMap<&str, usize> = nodes.keys().map(|&id| (id, 0)).collect();
    let mut outgoing: HashMap<&str, Vec<&str>> = HashMap::new();
    for edge in &definition.edges {
        if !nodes.contains_key(edge.from_node_id.as_str()) {
            return Err(invalid("Workflow edge has an unknown source node"));
        }
        let count = counts
            .get_mut(edge.to_node_id.as_str())
            .ok_or_else(|| invalid("Workflow edge has an unknown destination node"))?;
        *count += 1;
        outgoing
            .entry(&edge.from_node_id)
            .or_default()
            .push(&edge.to_node_id);
    }
    let mut roots: Vec<_> = counts
        .iter()
        .filter(|(_, count)| **count == 0)
        .map(|(&id, _)| id)
        .collect();
    let mut visited = 0;
    while let Some(id) = roots.pop() {
        visited += 1;
        for &next in outgoing.get(id).into_iter().flatten() {
            let count = counts.get_mut(next).expect("known destination");
            *count -= 1;
            if *count == 0 {
                roots.push(next);
            }
        }
    }
    if visited != nodes.len() {
        return Err(invalid("Workflow graph contains a cycle"));
    }
    let mut connected = HashSet::new();
    for edge in &definition.edges {
        let output = nodes[edge.from_node_id.as_str()]
            .outputs
            .iter()
            .find(|port| port.name == edge.from_port)
            .ok_or_else(|| invalid("Unknown workflow output port"))?;
        let input = nodes[edge.to_node_id.as_str()]
            .inputs
            .iter()
            .find(|port| port.name == edge.to_port)
            .ok_or_else(|| invalid("Unknown workflow input port"))?;
        if input.data_type != output.data_type {
            return Err(invalid("Workflow port data types do not match"));
        }
        if !connected.insert((edge.to_node_id.as_str(), input.name)) {
            return Err(invalid("Workflow input port has more than one connection"));
        }
    }
    for (&id, descriptor) in &nodes {
        for port in &descriptor.inputs {
            if port.required && !connected.contains(&(id, port.name)) {
                return Err(invalid("Required workflow input port is not connected"));
            }
        }
    }
    let types: HashSet<_> = nodes.values().map(|node| node.node_type).collect();
    if nodes.len() != 3 || types.len() != 3 || definition.edges.len() != 2 {
        return Err(invalid(
            "v0.7-beta supports one PDF source, extraction step, and draft step",
        ));
    }
    Ok(())
}

fn parse_page_ranges(value: &str) -> SaltResult<Vec<(u32, u32)>> {
    let invalid = || SaltError::InvalidInput("Use one-based PDF page ranges such as 1,3-5".into());
    if value.len() > 4096 {
        return Err(invalid());
    }
    let parse = |page: &str| {
        let page = page.trim();
        if page.is_empty() || !page.bytes().all(|byte| byte.is_ascii_digit()) {
            return Err(invalid());
        }
        page.parse::<u32>()
            .ok()
            .and_then(|page| page.checked_sub(1))
            .ok_or_else(invalid)
    };
    value
        .split(',')
        .map(|item| {
            let (first, last) = match item.split_once('-') {
                Some((a, b)) => (parse(a)?, parse(b)?),
                None => {
                    let page = parse(item)?;
                    (page, page)
                }
            };
            if last < first {
                return Err(invalid());
            }
            Ok((first, last))
        })
        .collect()
}

pub(crate) fn validate_page_range(range: &str) -> SaltResult<()> {
    parse_page_ranges(range).map(|_| ())
}

pub(crate) fn select_pages(
    range: Option<&str>,
    page_count: u32,
    max_pages: usize,
) -> SaltResult<Vec<u32>> {
    let ranges = match range {
        Some(value) => parse_page_ranges(value)?,
        None => vec![(0, page_count.saturating_sub(1))],
    };
    let mut selected = BTreeSet::new();
    for (first, last) in ranges {
        if last >= page_count {
            return Err(SaltError::InvalidInput(format!(
                "Requested page is outside this {page_count}-page PDF"
            )));
        }
        for index in first..=last {
            selected.insert(index);
            if selected.len() > max_pages {
                return Err(crate::pdf::budget_exceeded("page count"));
            }
        }
    }
    Ok(selected.into_iter().collect())
}
