mod sender;

use std::{env, process::ExitCode};

const USAGE: &str = "Usage: bubo-nightglass list | pair <address> | cast <tv>";

fn main() -> ExitCode {
    let args: Vec<_> = env::args().skip(1).collect();
    let result = match args.as_slice() {
        [cmd] if cmd == "list" => sender::list(),
        [cmd, address] if cmd == "pair" => sender::pair(address),
        [cmd, tv] if cmd == "cast" => sender::cast(tv),
        [cmd] if matches!(cmd.as_str(), "-h" | "--help") => {
            println!("{USAGE}");
            return ExitCode::SUCCESS;
        }
        _ => {
            eprintln!("{USAGE}");
            return ExitCode::from(2);
        }
    };
    if result.is_err() {
        eprintln!(
            "Bubo could not complete the request. Check the bridge, receiver and connection."
        );
        return ExitCode::FAILURE;
    }
    ExitCode::SUCCESS
}
